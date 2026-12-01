package com.wanted.chagok.screen.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.wanted.chagok.domain.account.api.OwnerAccountRegistrar;
import com.wanted.chagok.domain.item.api.ItemInitializer;
import com.wanted.chagok.domain.shop.api.ShopRegistrar;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.screen.admin.dto.ShopOpenRequest;
import com.wanted.chagok.screen.admin.dto.ShopOpenResponse;
import com.wanted.chagok.screen.admin.service.ShopOpenService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

/** API 32 조립: 정비소 → 사장 계정 → 기본 기준표 순서, 아이디 중복이면 기준표를 만들지 않는다. 트랜잭션 되돌림은 ShopOpenDbTest. DB 없음. */
class ShopOpenServiceTest {

    private final ShopRegistrar shops = mock(ShopRegistrar.class);
    private final OwnerAccountRegistrar owners = mock(OwnerAccountRegistrar.class);
    private final ItemInitializer items = mock(ItemInitializer.class);
    private final ShopOpenService service = new ShopOpenService(shops, owners, items);

    private ShopOpenRequest request() {
        return new ShopOpenRequest("새길카센터", "02-0000-0003", "123-45-67890", "서울시 새길구 새길로 1",
            new ShopOpenRequest.Owner("owner_new01", "정사장", "Temp#1234"));
    }

    @Test
    @DisplayName("정비소 → 사장 계정 → 기본 기준표 순서로 만들고 { shopId, ownerStaffId }를 돌려준다, 개설한 관리자 id를 넘긴다")
    void opensInOrder() {
        when(shops.register("새길카센터", "02-0000-0003", "123-45-67890", "서울시 새길구 새길로 1", 7L)).thenReturn(3L);
        when(owners.registerOwner(3L, "owner_new01", "정사장", "Temp#1234")).thenReturn(5L);

        ShopOpenResponse response = service.open(7L, request());

        assertThat(response).isEqualTo(new ShopOpenResponse(3L, 5L));
        InOrder order = inOrder(shops, owners, items);
        order.verify(shops).register("새길카센터", "02-0000-0003", "123-45-67890", "서울시 새길구 새길로 1", 7L);
        order.verify(owners).registerOwner(3L, "owner_new01", "정사장", "Temp#1234");
        order.verify(items).createDefaultItems(3L);
    }

    @Test
    @DisplayName("사장 아이디가 중복이면 409 CONFLICT가 그대로 나가고 기본 기준표는 만들지 않는다")
    void duplicateOwnerLoginStopsBeforeItems() {
        when(shops.register(anyString(), anyString(), anyString(), anyString(), anyLong())).thenReturn(3L);
        when(owners.registerOwner(3L, "owner_new01", "정사장", "Temp#1234")).thenThrow(new BusinessException(ErrorCode.CONFLICT));

        assertThatThrownBy(() -> service.open(7L, request()))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.CONFLICT));
        verify(items, never()).createDefaultItems(anyLong());
    }
}
