package com.wanted.chagok.domain.shop.service;

import com.wanted.chagok.domain.shop.dto.BrnCheck;
import com.wanted.chagok.domain.shop.dto.BusinessStatusResponse;
import com.wanted.chagok.domain.shop.dto.ShopProfileRequest;
import com.wanted.chagok.domain.shop.dto.ShopProfileResponse;
import com.wanted.chagok.domain.shop.dto.ShopProfileSaveResponse;
import com.wanted.chagok.domain.shop.entity.Shop;
import com.wanted.chagok.domain.shop.repository.ShopRepository;
import com.wanted.chagok.global.audit.AuditLog;
import com.wanted.chagok.global.audit.AuditLog.Event;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.auth.StaffRole;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 사장이 채우는 사업장정보 (P2-E1 API 67·68, 계약 chagok-docs#335 issuecomment-7382745373). 정비소는 토큰의 {@code shopId}만 쓴다(X8).
 *
 * <p>68 확인 순서: 400 형식({@code @Valid}) → 409 {@code CONCURRENT_MODIFICATION}(version) → 409 {@code CONFLICT}(다른 정비소와 같은
 * 사업자등록번호, D-104 — 32·54와 같은 {@link BrnDuplicateCheck}) → 사업자등록번호를 바꿀 때만 60과 같은 상태조회(휴업·폐업·미등록 400 {@code brn},
 * 조회 실패는 저장하고 {@code UNCHECKED}) → 저장·이력.
 */
@Service
@Transactional(readOnly = true)
public class ShopProfileService {

    static final String BRN_NOT_ACTIVE = "휴업·폐업했거나 등록되지 않은 사업자입니다.";
    static final String BUSINESS_HOURS = "businessHours";

    private final ShopRepository shopRepository;
    private final ShopHoursService hoursService;
    private final ShopLookupService lookupService;
    private final ShopChangeRecorder changeRecorder;
    private final BrnDuplicateCheck brnDuplicateCheck;
    private final EntityManager entityManager;
    private final Clock clock;

    public ShopProfileService(ShopRepository shopRepository, ShopHoursService hoursService, ShopLookupService lookupService,
                              ShopChangeRecorder changeRecorder, BrnDuplicateCheck brnDuplicateCheck, EntityManager entityManager,
                              Clock clock) {
        this.shopRepository = shopRepository;
        this.hoursService = hoursService;
        this.lookupService = lookupService;
        this.changeRecorder = changeRecorder;
        this.brnDuplicateCheck = brnDuplicateCheck;
        this.entityManager = entityManager;
        this.clock = clock;
    }

    /** API 67: 사장·정비사. 정비사에게는 대표자·사업자 정보와 누락 목록을 주지 않는다. */
    public ShopProfileResponse get(LoginStaff staff) {
        return toResponse(getShop(staff.shopId()), staff.role() == StaffRole.OWNER);
    }

    /**
     * API 68: 사장만(권한은 {@code SecurityConfig}).
     * LIMIT: 메서드 전체가 한 트랜잭션이라 외부 사업자 상태조회(60과 같은 시한) 동안 DB 커넥션을 잡고 있다. 행 잠금은 조회 뒤에 걸어 다른 저장은 막지 않는다.
     * <p>READ COMMITTED인 이유(16·19와 같음): 외부 조회를 기다리는 동안 70이 운영시간을 커밋하면, 잠근 뒤의 완료 판정·응답 {@code today}·
     * BRN 중복 재확인이 그 커밋을 봐야 한다. REPEATABLE READ면 첫 조회의 스냅샷이 남아 {@code profileCompleted = true}인데 {@code today = null}이 될 수 있다
     * (dyk816 리뷰, {@code ShopProfileConcurrencyDbTest}).
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ShopProfileSaveResponse update(LoginStaff staff, ShopProfileRequest request) {
        long shopId = staff.shopId();
        Shop shop = getShop(shopId);
        String brn = Shop.digitsOnly(request.brn());
        checkBeforeSave(shop, request.version(), brn);

        // 외부 상태조회는 행을 잠그기 전에 한다(조회가 느려도 다른 저장을 붙잡지 않는다). 잠근 뒤 version은 다시 비교한다.
        // BRN 중복 재확인은 잠근 뒤 최신 커밋을 읽지만 다른 정비소 행은 잠그지 않는다. 동시에 같은 번호면 둘 다 이 검사는 통과하고, 저장 때 DB UNIQUE(V10, 07 3.2)가 막아 409로 바꾼다
        // 저장된 번호도 숫자만으로 비교한다(32·54는 숫자만 저장하지만, 옛 행에 하이픈이 있어도 「변경」으로 보지 않게)
        boolean brnChanged = !brn.equals(Shop.digitsOnly(shop.getBrn()));
        BrnCheck brnCheck = brnChanged ? checkBusinessStatus(brn) : null;
        entityManager.refresh(shop, LockModeType.PESSIMISTIC_WRITE);
        checkBeforeSave(shop, request.version(), brn);
        if (brnChanged == brn.equals(Shop.digitsOnly(shop.getBrn()))) {
            // 조회와 잠금 사이에 다른 곳이 사업자등록번호를 바꿨다. 관리자 54도 이제 version을 올려(D-104) 보통은 위 version 재확인에서 걸리고,
            // 이 줄은 version을 거치지 않는 변경이 생겨도 상태조회 결과를 믿지 않게 하는 안전장치로 남긴다
            throw new BusinessException(ErrorCode.CONCURRENT_MODIFICATION);
        }

        recordChanges(shop, staff.staffId(), request, brn, brnCheck);
        shop.changeProfile(request.name(), request.phone(), request.ownerName(), request.ownerPhone(), brn, request.shopAddress());
        shop.completeProfileIfReady(shop.isHoursConfigured(), LocalDateTime.now(clock));
        brnDuplicateCheck.flushOrConflict(); // 같은 번호를 다른 정비소가 동시에 저장한 경합은 DB UNIQUE(V10)가 막고 409로 바꾼다
        AuditLog.ok(Event.SHOP_UPDATED, AuditLog.shop(shopId));
        return ShopProfileSaveResponse.of(toResponse(shop, true), brnCheck);
    }

    private void checkBeforeSave(Shop shop, int version, String brn) {
        if (shop.getProfileVersion() != version) {
            throw new BusinessException(ErrorCode.CONCURRENT_MODIFICATION);
        }
        // 32·54와 같은 검사 한 곳(D-104): 자기 정비소의 기존 번호를 그대로 두는 저장은 허용, 409에 fieldErrors brn
        brnDuplicateCheck.checkChange(shop, brn);
    }

    /** 60과 같은 조회(키·안전장치 #277 그대로). 시연 예외 번호는 확인된 것으로 본다. */
    private BrnCheck checkBusinessStatus(String brn) {
        BusinessStatusResponse result = lookupService.checkBusinessStatus(brn);
        return switch (result.status()) {
            case "ACTIVE", BusinessStatusResponse.DEMO_EXCEPTION -> new BrnCheck(BrnCheck.ACTIVE, result.checkedAt());
            case "UNAVAILABLE" -> new BrnCheck(BrnCheck.UNCHECKED, null);
            default -> throw BusinessException.invalidField("brn", BRN_NOT_ACTIVE);
        };
    }

    private void recordChanges(Shop shop, long staffId, ShopProfileRequest request, String brn, BrnCheck brnCheck) {
        long shopId = shop.getId();
        changeRecorder.byStaff(shopId, staffId, "name", shop.getName(), request.name());
        changeRecorder.byStaff(shopId, staffId, "phone", shop.getPhone(), request.phone());
        changeRecorder.byStaff(shopId, staffId, "ownerName", shop.getOwnerName(), request.ownerName());
        // 대표자 연락처·사업자등록번호는 값 대신 「변경됨」만(사용자 결정 2026-12-04)
        changeRecorder.byStaffMasked(shopId, staffId, "ownerPhone", shop.getOwnerPhone(), request.ownerPhone());
        changeRecorder.byStaffMasked(shopId, staffId, "brn", Shop.digitsOnly(shop.getBrn()), brn);
        changeRecorder.byStaff(shopId, staffId, "shopAddress", shop.getShopAddress(), request.shopAddress());
        if (brnCheck != null) {
            // 상태 미확인(UNCHECKED)도 이력에 남긴다(사용자 결정 ❓2 (가))
            changeRecorder.byStaff(shopId, staffId, "brnCheck", null, brnCheck.status());
        }
    }

    private ShopProfileResponse toResponse(Shop shop, boolean owner) {
        List<String> missing = null;
        if (owner) {
            missing = new ArrayList<>(shop.missingProfileFields());
            if (!shop.isHoursConfigured()) {
                missing.add(BUSINESS_HOURS);
            }
        }
        return new ShopProfileResponse(shop.getId(), shop.getName(), shop.getPhone(),
            owner ? shop.getOwnerName() : null, owner ? shop.getOwnerPhone() : null, owner ? shop.getBrn() : null,
            owner ? shop.getShopAddress() : null, shop.isProfileCompleted(), missing, shop.getProfileVersion(),
            hoursService.today(shop.getId()));
    }

    private Shop getShop(long shopId) {
        return shopRepository.findById(shopId).orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
    }
}
