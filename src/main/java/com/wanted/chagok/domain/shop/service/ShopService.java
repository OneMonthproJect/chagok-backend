package com.wanted.chagok.domain.shop.service;

import com.wanted.chagok.domain.shop.api.BusinessCalendar;
import com.wanted.chagok.domain.shop.api.BusinessHoursHistory;
import com.wanted.chagok.domain.shop.api.HoursConflictReason;
import com.wanted.chagok.domain.shop.api.ShopReader;
import com.wanted.chagok.domain.shop.api.ShopRef;
import com.wanted.chagok.domain.shop.api.ShopRegistrar;
import com.wanted.chagok.domain.shop.dto.ShopInfoResponse;
import com.wanted.chagok.domain.shop.dto.ShopInfoUpdateRequest;
import com.wanted.chagok.domain.shop.dto.ShopListItem;
import com.wanted.chagok.domain.shop.dto.ShopStatusResponse;
import com.wanted.chagok.domain.shop.entity.Shop;
import com.wanted.chagok.domain.shop.repository.ShopRepository;
import com.wanted.chagok.global.audit.AuditLog;
import com.wanted.chagok.global.audit.AuditLog.Event;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** {@link ShopReader}·{@link ShopRegistrar} 구현. 다른 도메인은 이 클래스가 아니라 {@code shop.api}만 본다. */
@Service
@Transactional(readOnly = true)
public class ShopService implements ShopReader, ShopRegistrar {

    private final ShopRepository shopRepository;
    private final ShopHoursService hoursService;
    private final BrnDuplicateCheck brnDuplicateCheck;
    private final ShopChangeRecorder changeRecorder;

    public ShopService(ShopRepository shopRepository, ShopHoursService hoursService, BrnDuplicateCheck brnDuplicateCheck,
                ShopChangeRecorder changeRecorder) {
        this.shopRepository = shopRepository;
        this.hoursService = hoursService;
        this.brnDuplicateCheck = brnDuplicateCheck;
        this.changeRecorder = changeRecorder;
    }

    @Override
    public Optional<ShopRef> findById(long shopId) {
        return shopRepository.findById(shopId)
            .map(shop -> new ShopRef(shop.getId(), shop.getName(), shop.getPhone(), shop.isSuspended(), shop.isProfileCompleted()));
    }

    /** 운영시간 판정 재료(P2-E1). 미설정이면 빈 값. */
    @Override
    public Optional<BusinessCalendar> findCalendar(long shopId) {
        return hoursService.calendar(shopId);
    }

    @Override
    public BusinessHoursHistory findHoursHistory(long shopId, LocalDate from, LocalDate to) {
        return hoursService.history(shopId, from, to);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<HoursConflictReason> findHoursConflict(long shopId, LocalDateTime at) {
        return hoursService.calendar(shopId).flatMap(calendar -> calendar.conflictAt(at));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockHoursForBooking(long shopId) {
        shopRepository.lockForShare(shopId);
    }

    /**
     * API 32: 정비소 한 행만 만든다. 사장 계정·기본 기준표는 호출하는 쪽이 각 도메인 api로 같은 트랜잭션에서 만든다.
     * 다른 정비소에 같은 사업자등록번호면 409 {@code CONFLICT}(D-104) — 사장 계정보다 먼저라 32 확인 순서는 400 → 409 번호 → 409 아이디.
     */
    @Override
    @Transactional
    public long register(String name, String phone, String brn, String shopAddress, long createdByAdminId) {
        brnDuplicateCheck.checkNew(brn);
        // IDENTITY라 save에서 바로 INSERT한다 — 같은 번호가 동시에 오면 둘째가 여기서 uk_shop_brn_key에 걸려 409
        return brnDuplicateCheck.guard(() -> shopRepository.save(Shop.open(name, phone, brn, shopAddress, createdByAdminId))).getId();
    }

    /** API 31: 모든 정비소(정지 포함), {@code shopId} 오름차순. 없으면 빈 목록. */
    public List<ShopListItem> findAll() {
        return shopRepository.findAllByOrderByIdAsc().stream().map(ShopListItem::from).toList();
    }

    /** API 33: 없는 정비소 404 → 이미 정지면 409 {@code INVALID_STATUS_TRANSITION}(Entity) → 저장 (08 8.1 33·34 확인 순서). */
    @Transactional
    public ShopStatusResponse suspend(long shopId) {
        Shop shop = getShop(shopId);
        shop.suspend();
        AuditLog.ok(Event.SHOP_SUSPENDED, AuditLog.shop(shopId));
        return ShopStatusResponse.from(shop);
    }

    /** API 34: 없는 정비소 404 → 이미 이용 중이면 409 {@code INVALID_STATUS_TRANSITION}(Entity) → 저장. */
    @Transactional
    public ShopStatusResponse resume(long shopId) {
        Shop shop = getShop(shopId);
        shop.resume();
        AuditLog.ok(Event.SHOP_RESUMED, AuditLog.shop(shopId));
        return ShopStatusResponse.from(shop);
    }

    /** API 53: 정비소 정보(수정 화면이 최신 값을 채울 때). 없는 정비소 404. */
    public ShopInfoResponse findInfo(long shopId) {
        return ShopInfoResponse.from(getShop(shopId));
    }

    /**
     * API 54 (chagok-docs#301, D-104): 형식 400({@code @Valid}) → 없는 정비소 404 → 행 잠금 → 409 {@code CONCURRENT_MODIFICATION}(사업장정보
     * version, 68과 같은 값) → 409 {@code CONFLICT}(다른 정비소와 같은 사업자등록번호) → 네 칸 저장·version 증가·변경 이력({@code ADMIN}).
     * 정지 정비소도 바꿀 수 있다. 네 칸이 모두 같으면 version·이력 모두 그대로다(22와 같음). 행을 잠그므로 같은 정비소의 68·70·71·72와
     * 차례로 처리되고, 54가 먼저 저장하면 68은 version이 달라 409가 된다.
     */
    @Transactional
    public ShopInfoResponse updateInfo(long adminId, long shopId, ShopInfoUpdateRequest request) {
        Shop shop = shopRepository.findForUpdate(shopId).orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        if (shop.getProfileVersion() != request.version()) {
            throw new BusinessException(ErrorCode.CONCURRENT_MODIFICATION);
        }
        brnDuplicateCheck.checkChange(shop, request.brn());

        changeRecorder.byAdmin(shopId, adminId, "name", shop.getName(), request.name());
        changeRecorder.byAdmin(shopId, adminId, "phone", shop.getPhone(), request.phone());
        // 사업자등록번호는 68과 같이 값 대신 「변경됨」만(07 4.6, 사용자 결정 2026-12-04)
        changeRecorder.byAdminMasked(shopId, adminId, "brn", Shop.digitsOnly(shop.getBrn()), Shop.digitsOnly(request.brn()));
        changeRecorder.byAdmin(shopId, adminId, "shopAddress", shop.getShopAddress(), request.shopAddress());
        if (shop.changeInfo(request.name(), request.phone(), request.brn(), request.shopAddress())) {
            // 커밋 때가 아니라 여기서 UPDATE를 보내 uk_shop_brn_key 위반을 409로 바꾼다(동시 저장의 둘째)
            brnDuplicateCheck.guard(() -> {
                shopRepository.flush();
                return null;
            });
            AuditLog.ok(Event.SHOP_UPDATED, AuditLog.shop(shopId));
        }
        return ShopInfoResponse.from(shop);
    }

    // 서비스 관리자 API라 정비소 소유 확인(getOwned)이 아니라 id로 직접 찾는다
    private Shop getShop(long shopId) {
        return shopRepository.findById(shopId).orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
    }
}
