package com.wanted.chagok.domain.customer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.wanted.chagok.domain.customer.api.CustomerStatus;
import com.wanted.chagok.domain.customer.entity.Customer;
import com.wanted.chagok.domain.customer.entity.Vehicle;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** 고객·차량 상태 전이 규칙 (04 F-CUS-10, K12). DB 없이 Entity만 본다. */
class CustomerLifecycleEntityTest {

    private static Customer customer(CustomerStatus status) {
        Customer c = Customer.register(1, "김민수", "010-0000-0001", true);
        ReflectionTestUtils.setField(c, "status", status);
        return c;
    }

    private static void assertTransitionRejected(Runnable action) {
        assertThatThrownBy(action::run)
            .isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_STATUS_TRANSITION));
    }

    @Test
    @DisplayName("새 고객은 ACTIVE, 새 차량은 활성이다")
    void defaults() {
        assertThat(Customer.register(1, "가", "010", true).getStatus()).isEqualTo(CustomerStatus.ACTIVE);
        assertThat(Vehicle.register(1, 1, "12가3456", "K3", null, null).isActive()).isTrue();
    }

    @Test
    @DisplayName("고객: ACTIVE → INACTIVE → ACTIVE")
    void customerRoundTrip() {
        Customer c = customer(CustomerStatus.ACTIVE);
        c.deactivate();
        assertThat(c.getStatus()).isEqualTo(CustomerStatus.INACTIVE);
        c.activate();
        assertThat(c.getStatus()).isEqualTo(CustomerStatus.ACTIVE);
    }

    @Test
    @DisplayName("K12 고객: 이미 비활성인데 비활성화, 이미 활성인데 활성화는 409(멱등 아님)")
    void customerAlreadyInState() {
        assertTransitionRejected(() -> customer(CustomerStatus.INACTIVE).deactivate());
        assertTransitionRejected(() -> customer(CustomerStatus.ACTIVE).activate());
    }

    @Test
    @DisplayName("K13 고객: 익명화 고객은 비활성화·활성화·삭제 확인·활성 확인 모두 409")
    void anonymizedCustomerRejectsEverything() {
        assertTransitionRejected(() -> customer(CustomerStatus.ANONYMIZED).deactivate());
        assertTransitionRejected(() -> customer(CustomerStatus.ANONYMIZED).activate());
        assertTransitionRejected(() -> customer(CustomerStatus.ANONYMIZED).requireDeletable());
        assertTransitionRejected(() -> customer(CustomerStatus.ANONYMIZED).requireActive());
    }

    @Test
    @DisplayName("비활성 고객은 삭제 확인을 통과하지만 requireActive는 409")
    void inactiveCustomer() {
        customer(CustomerStatus.INACTIVE).requireDeletable();
        assertTransitionRejected(() -> customer(CustomerStatus.INACTIVE).requireActive());
    }

    @Test
    @DisplayName("K12 차량: 활성 ↔ 비활성, 이미 그 상태면 409")
    void vehicleTransitions() {
        Vehicle v = Vehicle.register(1, 1, "12가3456", "K3", null, null);
        assertTransitionRejected(v::activate);
        v.deactivate();
        assertThat(v.isActive()).isFalse();
        assertTransitionRejected(v::deactivate);
        assertTransitionRejected(v::requireActive);
        v.activate();
        assertThat(v.isActive()).isTrue();
        v.requireActive();
    }
}
