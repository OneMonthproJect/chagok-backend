package com.wanted.chagok.domain.shop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.wanted.chagok.domain.shop.entity.Shop;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** 정비소 정지·재개 상태 전이 (08 8.1 33·34): 같은 요청을 한 번 더 부르면 409이고 상태는 그대로다. DB 없음. */
class ShopTest {

    private Shop shop(String status) {
        try {
            var ctor = Shop.class.getDeclaredConstructor();
            ctor.setAccessible(true);
            Shop shop = ctor.newInstance();
            ReflectionTestUtils.setField(shop, "status", status);
            return shop;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    @DisplayName("32: 개설하면 ACTIVE이고 사업자등록번호는 하이픈을 뺀 숫자로 저장하며 개설한 관리자를 기록한다")
    void openCreatesActiveShopWithDigitsOnlyBrn() {
        Shop shop = Shop.open("새길카센터", "02-0000-0003", "123-45-67890", "서울시 새길구 새길로 1", 7L);

        assertThat(shop.getName()).isEqualTo("새길카센터");
        assertThat(shop.getPhone()).isEqualTo("02-0000-0003");
        assertThat(shop.getStatus()).isEqualTo("ACTIVE");
        assertThat(shop.isSuspended()).isFalse();
        assertThat((String) ReflectionTestUtils.getField(shop, "brn")).isEqualTo("1234567890");
        assertThat((String) ReflectionTestUtils.getField(shop, "shopAddress")).isEqualTo("서울시 새길구 새길로 1");
        assertThat((Long) ReflectionTestUtils.getField(shop, "createdByAdminId")).isEqualTo(7L);
    }

    @Test
    @DisplayName("33: 이용 중 → 정지")
    void suspendActive() {
        Shop shop = shop("ACTIVE");
        shop.suspend();
        assertThat(shop.getStatus()).isEqualTo("SUSPENDED");
        assertThat(shop.isSuspended()).isTrue();
    }

    @Test
    @DisplayName("34: 정지 → 이용 중")
    void resumeSuspended() {
        Shop shop = shop("SUSPENDED");
        shop.resume();
        assertThat(shop.getStatus()).isEqualTo("ACTIVE");
        assertThat(shop.isSuspended()).isFalse();
    }

    @Test
    @DisplayName("33: 이미 정지인 정비소를 또 정지하면 409 INVALID_STATUS_TRANSITION, 상태는 그대로")
    void suspendTwiceFails() {
        Shop shop = shop("SUSPENDED");
        assertThatThrownBy(shop::suspend)
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_STATUS_TRANSITION));
        assertThat(shop.getStatus()).isEqualTo("SUSPENDED");
    }

    @Test
    @DisplayName("34: 이미 이용 중인 정비소를 재개하면 409 INVALID_STATUS_TRANSITION, 상태는 그대로")
    void resumeActiveFails() {
        Shop shop = shop("ACTIVE");
        assertThatThrownBy(shop::resume)
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_STATUS_TRANSITION));
        assertThat(shop.getStatus()).isEqualTo("ACTIVE");
    }
}
