package com.wanted.chagok.domain.shop.service;

import com.wanted.chagok.domain.shop.api.ShopReader;
import com.wanted.chagok.domain.shop.api.ShopRef;
import com.wanted.chagok.domain.shop.api.ShopRegistrar;
import com.wanted.chagok.domain.shop.dto.ShopListItem;
import com.wanted.chagok.domain.shop.dto.ShopStatusResponse;
import com.wanted.chagok.domain.shop.entity.Shop;
import com.wanted.chagok.domain.shop.repository.ShopRepository;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** {@link ShopReader}·{@link ShopRegistrar} 구현. 다른 도메인은 이 클래스가 아니라 {@code shop.api}만 본다. */
@Service
@Transactional(readOnly = true)
public class ShopService implements ShopReader, ShopRegistrar {

    private final ShopRepository shopRepository;

    public ShopService(ShopRepository shopRepository) {
        this.shopRepository = shopRepository;
    }

    @Override
    public Optional<ShopRef> findById(long shopId) {
        return shopRepository.findById(shopId)
            .map(shop -> new ShopRef(shop.getId(), shop.getName(), shop.getPhone(), shop.isSuspended()));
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
        return ShopStatusResponse.from(shop);
    }

    /** API 34: 없는 정비소 404 → 이미 이용 중이면 409 {@code INVALID_STATUS_TRANSITION}(Entity) → 저장. */
    @Transactional
    public ShopStatusResponse resume(long shopId) {
        Shop shop = getShop(shopId);
        shop.resume();
        return ShopStatusResponse.from(shop);
    }

    // 서비스 관리자 API라 정비소 소유 확인(getOwned)이 아니라 id로 직접 찾는다
    private Shop getShop(long shopId) {
        return shopRepository.findById(shopId).orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
    }
}
