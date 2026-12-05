package com.wanted.chagok.domain.customer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.wanted.chagok.domain.customer.api.CustomerStatus;
import com.wanted.chagok.domain.customer.entity.Customer;
import com.wanted.chagok.domain.customer.entity.Vehicle;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import java.time.LocalDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** 익명화 상태 변경 규칙 (04 F-CUS-11, K7, D-82). DB 없이 Entity만 본다. */
class CustomerAnonymizeEntityTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 1, 10, 0, 0);

    @Test
    @DisplayName("K7 익명화: 이름·연락처 파기, 동의 해제, 상태와 시각이 함께 바뀐다")
    void anonymizeClearsPersonalData() {
        Customer c = Customer.register(1, "김민수", "010-1234-5678", true);

        c.anonymize(NOW);

        assertThat(c.getName()).isEqualTo("(삭제된 고객)");
        assertThat(c.getPhone()).isEmpty();
        assertThat(c.isConsent()).isFalse();
        assertThat(c.getStatus()).isEqualTo(CustomerStatus.ANONYMIZED);
        assertThat(c.getAnonymizedAt()).isEqualTo(NOW);
    }

    @Test
    @DisplayName("비활성 고객도 익명화할 수 있다 (08 8.4)")
    void inactiveCustomerCanBeAnonymized() {
        Customer c = Customer.register(1, "김민수", "010-1234-5678", true);
        c.deactivate();

        c.anonymize(NOW);

        assertThat(c.getStatus()).isEqualTo(CustomerStatus.ANONYMIZED);
    }

    @Test
    @DisplayName("K20 이미 익명화한 고객은 다시 익명화할 수 없고(멱등 아님) 시각도 그대로다")
    void anonymizeTwiceIsRejected() {
        Customer c = Customer.register(1, "김민수", "010-1234-5678", true);
        c.anonymize(NOW);

        assertThatThrownBy(() -> c.anonymize(NOW.plusDays(1)))
            .isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_STATUS_TRANSITION));
        assertThat(c.getAnonymizedAt()).isEqualTo(NOW);
    }

    @Test
    @DisplayName("D-82 차량 번호는 익명-{vehicleId}로 바뀌고 차종·연식·주행거리·active는 그대로다")
    void anonymizePlateKeepsOtherFields() {
        Vehicle v = Vehicle.register(1, 1, "12가3456", "K3", 2020, 45000);
        ReflectionTestUtils.setField(v, "id", 31L);
        v.deactivate();

        v.anonymizePlate();

        assertThat(v.getPlateNumber()).isEqualTo("익명-31");
        assertThat(v.getModel()).isEqualTo("K3");
        assertThat(v.getModelYear()).isEqualTo(2020);
        assertThat(v.getLatestMileage()).isEqualTo(45000);
        assertThat(v.isActive()).isFalse();
    }
}
