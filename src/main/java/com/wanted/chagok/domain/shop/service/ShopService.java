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

    public ShopService(ShopRepository shopRepository, ShopHoursService hoursService) {
        this.shopRepository = shopRepository;
        this.hoursService = hoursService;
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

    /** API 32: 정비소 한 행만 만든다. 사장 계정·기본 기준표는 호출하는 쪽이 각 도메인 api로 같은 트랜잭션에서 만든다. */
    @Override
    @Transactional
    public long register(String name, String phone, String brn, String shopAddress, long createdByAdminId) {
        return shopRepository.save(Shop.open(name, phone, brn, shopAddress, createdByAdminId)).getId();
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
     * API 54: 없는 정비소 404 → 네 칸만 바꿔 저장(한 트랜잭션, chagok-docs#301). 형식 검증(400)은 그보다 앞에서 {@code @Valid}가 했다.
     * 정지 정비소도 바꿀 수 있고, 동시 수정은 마지막 저장이 이긴다({@code shop}에 {@code version} 없음, DB 변경 없음).
     */
    @Transactional
    public ShopInfoResponse updateInfo(long shopId, ShopInfoUpdateRequest request) {
        Shop shop = getShop(shopId);
        shop.changeInfo(request.name(), request.phone(), request.brn(), request.shopAddress());
        AuditLog.ok(Event.SHOP_UPDATED, AuditLog.shop(shopId));
        return ShopInfoResponse.from(shop);
    }

    // 서비스 관리자 API라 정비소 소유 확인(getOwned)이 아니라 id로 직접 찾는다
    private Shop getShop(long shopId) {
        return shopRepository.findById(shopId).orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
    }
}
