package com.wanted.chagok.screen.admin.service;

import com.wanted.chagok.domain.account.api.OwnerAccountRegistrar;
import com.wanted.chagok.domain.item.api.ItemInitializer;
import com.wanted.chagok.domain.shop.api.ShopRegistrar;
import com.wanted.chagok.screen.admin.dto.ShopOpenRequest;
import com.wanted.chagok.screen.admin.dto.ShopOpenResponse;
import com.wanted.chagok.global.audit.AuditLog;
import com.wanted.chagok.global.audit.AuditLog.Event;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 정비소 개설 (API 32, F-ADM-01, D-74). 정비소·사장 계정·기본 기준표 6행은 세 도메인(shop·account·item)에 걸쳐 있어 화면 조립 층이 한
 * 트랜잭션 안에서 각 도메인 {@code api}의 생성 메서드를 차례로 부른다. 새 도메인 간 의존을 만들지 않는다(CONVENTIONS 3장).
 * 사장 아이디가 중복이면 account가 409 {@code CONFLICT}를 던지고, 이 트랜잭션이 되돌려지므로 정비소·기준표도 만들어지지 않는다.
 * 서비스 관리자만 부를 수 있다는 것은 {@code SecurityConfig}의 URL 규칙이 본다(CONVENTIONS 4장).
 */
@Service
public class ShopOpenService {

    private final ShopRegistrar shopRegistrar;
    private final OwnerAccountRegistrar ownerAccountRegistrar;
    private final ItemInitializer itemInitializer;

    public ShopOpenService(ShopRegistrar shopRegistrar, OwnerAccountRegistrar ownerAccountRegistrar, ItemInitializer itemInitializer) {
        this.shopRegistrar = shopRegistrar;
        this.ownerAccountRegistrar = ownerAccountRegistrar;
        this.itemInitializer = itemInitializer;
    }

    /**
     * 순서: 정비소 → 사장 계정(아이디 중복이면 여기서 409, 앞 단계까지 되돌림) → 기본 기준표 6행.
     *
     * @param adminId 개설하는 서비스 관리자(토큰의 {@code adminId})
     */
    @Transactional
    public ShopOpenResponse open(long adminId, ShopOpenRequest request) {
        long shopId = shopRegistrar.register(request.name(), request.phone(), request.brn(), request.shopAddress(), adminId);
        ShopOpenRequest.Owner owner = request.owner();
        long ownerStaffId = ownerAccountRegistrar.registerOwner(shopId, owner.loginId(), owner.name(), owner.temporaryPassword());
        itemInitializer.createDefaultItems(shopId);
        AuditLog.ok(Event.SHOP_CREATED, AuditLog.shop(shopId));
        return new ShopOpenResponse(shopId, ownerStaffId);
    }
}
