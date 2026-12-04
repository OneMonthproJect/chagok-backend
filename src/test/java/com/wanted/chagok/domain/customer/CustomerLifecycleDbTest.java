package com.wanted.chagok.domain.customer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.wanted.chagok.domain.customer.api.CustomerPage;
import com.wanted.chagok.domain.customer.api.CustomerReader;
import com.wanted.chagok.domain.customer.api.CustomerRef;
import com.wanted.chagok.domain.customer.api.CustomerStatus;
import com.wanted.chagok.domain.customer.api.CustomerWriter;
import com.wanted.chagok.domain.customer.api.VehicleRef;
import com.wanted.chagok.domain.customer.api.VehicleSummary;
import com.wanted.chagok.domain.customer.dto.CustomerCreateRequest;
import com.wanted.chagok.domain.customer.dto.CustomerCreateRequest.VehicleInput;
import com.wanted.chagok.domain.customer.dto.CustomerCreateResponse;
import com.wanted.chagok.domain.customer.dto.VehicleAddResponse;
import com.wanted.chagok.domain.customer.dto.VehicleDetailResponse;
import com.wanted.chagok.domain.customer.service.CustomerService;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.global.web.PageLimit;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import jakarta.persistence.EntityManager;

/**
 * 고객·차량 비활성화·삭제의 customer 쪽 규칙 (04 F-CUS-10 K2·K3·K4·K12~K14·K16·K17, X7·X15). 새 컬럼(status·active, V4)이
 * Entity와 맞는지(ddl-auto: validate)도 함께 본다. 빈 MySQL이 필요하다(./gradlew dbTest). 테스트 트랜잭션은 롤백한다.
 * 익명화(F-CUS-11)는 아직 코드가 없어 status = 'ANONYMIZED'를 SQL로 직접 넣어 확인한다.
 */
@Tag("db")
@SpringBootTest
@Transactional
class CustomerLifecycleDbTest {

    @Autowired
    private CustomerService service;

    @Autowired
    private CustomerReader reader;

    @Autowired
    private CustomerWriter writer;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private EntityManager em;

    private long shopA;
    private long shopB;
    private long staffA;
    private long staffB;

    @BeforeEach
    void shops() {
        jdbc.update("INSERT INTO shop (name, phone, status, created_at) VALUES ('A정비소', '02-000-0001', 'ACTIVE', NOW())");
        shopA = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        jdbc.update("INSERT INTO shop (name, phone, status, created_at) VALUES ('B정비소', '02-000-0002', 'ACTIVE', NOW())");
        shopB = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        // 동의 이력(P2-B5)의 변경 직원은 그 정비소 직원이어야 한다 (복합 FK)
        staffA = insertStaff(shopA, "clc-a-mech");
        staffB = insertStaff(shopB, "clc-b-mech");
    }

    private long insertStaff(long shopId, String loginId) {
        jdbc.update("INSERT INTO staff (shop_id, login_id, password_hash, name, role, created_at) VALUES (?, ?, 'x', '김정비', 'MECHANIC', NOW())",
            shopId, loginId);
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private CustomerCreateResponse register(long shopId, String name, String plate) {
        return service.register(shopId, shopId == shopA ? staffA : staffB, new CustomerCreateRequest(name, "010-0000-0001", true,
            new VehicleInput(plate, "아반떼", 2019, 10_000)));
    }

    /** SQL로 값을 바꾼 뒤 영속성 컨텍스트를 비워, 다음 읽기가 DB 값을 보게 한다. */
    private void sql(String statement, Object... args) {
        em.flush();
        jdbc.update(statement, args);
        em.clear();
    }

    private void setStatus(long customerId, String status) {
        if ("ANONYMIZED".equals(status)) {
            sql("UPDATE customer SET status = 'ANONYMIZED', anonymized_at = NOW() WHERE id = ?", customerId);
        } else {
            sql("UPDATE customer SET status = ?, anonymized_at = NULL WHERE id = ?", status, customerId);
        }
    }

    private static void assertCode(Runnable action, ErrorCode code) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BusinessException.class,
            e -> assertThat(e.code()).isEqualTo(code));
    }

    private List<Long> listed(long shopId, boolean includeInactive) {
        return reader.search(shopId, null, PageLimit.of(null, null), includeInactive, true).items().stream()
            .map(CustomerPage.Item::customerId).toList();
    }

    @Test
    @DisplayName("K3 05: 비활성 고객은 기본 제외, includeInactive=true면 포함(status 표시), 익명화 고객은 어느 쪽에도 없다")
    void search_includeInactive() {
        long active = register(shopA, "활성", "11가0001").customerId();
        long inactive = register(shopA, "비활성", "11가0002").customerId();
        long anonymized = register(shopA, "익명", "11가0003").customerId();
        setStatus(inactive, "INACTIVE");
        setStatus(anonymized, "ANONYMIZED");

        assertThat(listed(shopA, false)).containsExactly(active);
        assertThat(listed(shopA, true)).containsExactly(inactive, active);
        assertThat(reader.search(shopA, null, PageLimit.of(null, null), true, true).items())
            .extracting(CustomerPage.Item::status)
            .containsExactly(CustomerStatus.INACTIVE, CustomerStatus.ACTIVE);
        // 검색어가 있는 경로도 같다
        assertThat(reader.search(shopA, "11가0002", PageLimit.of(null, null), false, true).items()).isEmpty();
        assertThat(reader.search(shopA, "11가0002", PageLimit.of(null, null), true, true).items()).hasSize(1);
        assertThat(reader.search(shopA, "11가0003", PageLimit.of(null, null), true, true).items()).isEmpty();
    }

    @Test
    @DisplayName("X7 05: includeInactive=true여도 다른 정비소 고객은 나오지 않는다")
    void search_includeInactive_isolation() {
        long a = register(shopA, "A고객", "11가0001").customerId();
        long b = register(shopB, "B고객", "22나0001").customerId();
        setStatus(b, "INACTIVE");

        assertThat(listed(shopA, true)).containsExactly(a);
        assertThat(listed(shopB, true)).containsExactly(b);
    }

    @Test
    @DisplayName("K4 14: 재점검 대상 재료는 활성 고객의 활성 차량만. K17 고객을 다시 활성화하면 차량은 원래 값 그대로 돌아온다")
    void consentedVehicles_excludesInactive_andRestoresAfterActivate() {
        CustomerCreateResponse c = register(shopA, "김민수", "11가0001");
        VehicleAddResponse second = service.addVehicle(shopA, c.customerId(), new VehicleInput("11가0002", "K3", 2020, null));
        // 차량 하나는 따로 비활성
        sql("UPDATE vehicle SET active = FALSE WHERE id = ?", second.vehicleId());
        assertThat(reader.findConsentedVehicles(shopA)).extracting(VehicleSummary::vehicleId)
            .containsExactly(c.vehicleId());

        writer.lockCustomerForDeactivate(shopA, c.customerId());
        writer.deactivateCustomer(shopA, c.customerId());
        assertThat(reader.findConsentedVehicles(shopA)).isEmpty();
        // 고객을 꺼도 차량 active는 그대로
        assertThat(jdbc.queryForList("SELECT active FROM vehicle WHERE customer_id = ? ORDER BY id", Boolean.class,
            c.customerId())).containsExactly(true, false);

        writer.lockCustomerForActivate(shopA, c.customerId());
        writer.activateCustomer(shopA, c.customerId());
        assertThat(reader.findConsentedVehicles(shopA)).extracting(VehicleSummary::vehicleId)
            .containsExactly(c.vehicleId()); // 따로 끈 차량은 비활성으로 남는다
    }

    @Test
    @DisplayName("K16 방문·예약·정비 기록의 차량 잠금 조회: 비활성 차량·비활성 고객(활성 차량 포함)·익명화 고객은 409, 다시 활성화하면 통과")
    void getOwnedVehicleForVisit_requiresActive() {
        CustomerCreateResponse c = register(shopA, "김민수", "11가0001");
        assertThat(writer.getOwnedVehicleForVisit(shopA, c.vehicleId()).active()).isTrue();

        sql("UPDATE vehicle SET active = FALSE WHERE id = ?", c.vehicleId());
        assertCode(() -> writer.getOwnedVehicleForVisit(shopA, c.vehicleId()), ErrorCode.INVALID_STATUS_TRANSITION);
        sql("UPDATE vehicle SET active = TRUE WHERE id = ?", c.vehicleId());

        setStatus(c.customerId(), "INACTIVE");
        assertCode(() -> writer.getOwnedVehicleForVisit(shopA, c.vehicleId()), ErrorCode.INVALID_STATUS_TRANSITION);
        setStatus(c.customerId(), "ANONYMIZED");
        assertCode(() -> writer.getOwnedVehicleForVisit(shopA, c.vehicleId()), ErrorCode.INVALID_STATUS_TRANSITION);
        setStatus(c.customerId(), "ACTIVE");
        assertThat(writer.getOwnedVehicleForVisit(shopA, c.vehicleId()).vehicleId()).isEqualTo(c.vehicleId());
    }

    @Test
    @DisplayName("K16 08: 비활성·익명화 고객에 차량 추가는 409, 저장 안 됨")
    void addVehicle_rejectedForNonActiveCustomer() {
        CustomerCreateResponse c = register(shopA, "김민수", "11가0001");
        for (String status : List.of("INACTIVE", "ANONYMIZED")) {
            setStatus(c.customerId(), status);
            assertCode(() -> service.addVehicle(shopA, c.customerId(), new VehicleInput("22나0002", "K3", 2020, null)),
                ErrorCode.INVALID_STATUS_TRANSITION);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM vehicle WHERE customer_id = ?", Integer.class,
            c.customerId())).isEqualTo(1);
    }

    @Test
    @DisplayName("K16 07·09 조회: 비활성 고객도 상세·차량 상세가 나오고 status·active를 싣는다(차량 active는 자기 값)")
    void reads_workForInactiveCustomer() {
        CustomerCreateResponse c = register(shopA, "김민수", "11가0001");
        setStatus(c.customerId(), "INACTIVE");

        CustomerRef ref = reader.getOwnedCustomer(shopA, c.customerId());
        assertThat(ref.status()).isEqualTo(CustomerStatus.INACTIVE);
        assertThat(ref.vehicles()).extracting(VehicleRef::active).containsExactly(true);
        VehicleDetailResponse detail = service.getVehicleDetail(shopA, c.vehicleId());
        assertThat(detail.active()).isTrue();
        assertThat(reader.getOwnedVehicle(shopA, c.vehicleId()).vehicleId()).isEqualTo(c.vehicleId());
    }

    @Test
    @DisplayName("K12·K13 고객: 지금 상태가 맞지 않으면 409 (이미 비활성/활성, 익명화)")
    void customerLocks_checkCurrentState() {
        long id = register(shopA, "김민수", "11가0001").customerId();

        assertCode(() -> writer.lockCustomerForActivate(shopA, id), ErrorCode.INVALID_STATUS_TRANSITION);
        writer.lockCustomerForDeactivate(shopA, id);
        setStatus(id, "INACTIVE");
        assertCode(() -> writer.lockCustomerForDeactivate(shopA, id), ErrorCode.INVALID_STATUS_TRANSITION);
        writer.lockCustomerForActivate(shopA, id);
        writer.lockCustomerForDelete(shopA, id); // 비활성도 삭제 판정 대상(이력은 호출한 쪽이 본다)

        setStatus(id, "ANONYMIZED");
        assertCode(() -> writer.lockCustomerForDeactivate(shopA, id), ErrorCode.INVALID_STATUS_TRANSITION);
        assertCode(() -> writer.lockCustomerForActivate(shopA, id), ErrorCode.INVALID_STATUS_TRANSITION);
        assertCode(() -> writer.lockCustomerForDelete(shopA, id), ErrorCode.INVALID_STATUS_TRANSITION);
    }

    @Test
    @DisplayName("K12·K14 차량: 이미 그 상태면 409, 고객이 활성이 아니면 비활성화·활성화 모두 409, 고객을 켜면 성공")
    void vehicleLocks_checkCurrentState() {
        CustomerCreateResponse c = register(shopA, "김민수", "11가0001");

        assertCode(() -> writer.lockVehicleForActivate(shopA, c.vehicleId()), ErrorCode.INVALID_STATUS_TRANSITION);
        writer.lockVehicleForDeactivate(shopA, c.vehicleId());
        assertThat(writer.deactivateVehicle(shopA, c.vehicleId())).isFalse();
        assertCode(() -> writer.lockVehicleForDeactivate(shopA, c.vehicleId()), ErrorCode.INVALID_STATUS_TRANSITION);
        writer.lockVehicleForActivate(shopA, c.vehicleId());

        setStatus(c.customerId(), "INACTIVE");
        assertCode(() -> writer.lockVehicleForActivate(shopA, c.vehicleId()), ErrorCode.INVALID_STATUS_TRANSITION);
        sql("UPDATE vehicle SET active = TRUE WHERE id = ?", c.vehicleId());
        assertCode(() -> writer.lockVehicleForDeactivate(shopA, c.vehicleId()), ErrorCode.INVALID_STATUS_TRANSITION);

        setStatus(c.customerId(), "ACTIVE");
        writer.lockVehicleForDeactivate(shopA, c.vehicleId());
        assertThat(writer.deactivateVehicle(shopA, c.vehicleId())).isFalse();
        writer.lockVehicleForActivate(shopA, c.vehicleId());
        assertThat(writer.activateVehicle(shopA, c.vehicleId())).isTrue();
    }

    @Test
    @DisplayName("K2 삭제: 고객과 그 차량 모두 사라지고, 다른 고객은 그대로")
    void deleteCustomerWithVehicles() {
        CustomerCreateResponse c = register(shopA, "삭제", "11가0001");
        VehicleAddResponse second = service.addVehicle(shopA, c.customerId(), new VehicleInput("11가0002", "K3", 2020, null));
        long other = register(shopA, "남음", "11가0003").customerId();

        CustomerRef locked = writer.lockCustomerForDelete(shopA, c.customerId());
        assertThat(locked.vehicles()).extracting(VehicleRef::vehicleId).containsExactly(c.vehicleId(), second.vehicleId());
        writer.deleteCustomerWithVehicles(shopA, c.customerId());

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM customer WHERE id = ?", Integer.class, c.customerId())).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM vehicle WHERE customer_id = ?", Integer.class, c.customerId()))
            .isZero();
        // 동의 이력은 고객과 함께 지워진다(P2-B5, 계약 chagok-docs#323). register가 이력 1행을 만들었으므로 삭제 코드가 빠지면 여기서 잡힌다
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM customer_consent_history WHERE customer_id = ?", Integer.class,
            c.customerId())).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM customer WHERE id = ?", Integer.class, other)).isEqualTo(1);
    }

    @Test
    @DisplayName("X15·K9 다른 정비소 고객·차량 id는 404이고 B 데이터는 그대로")
    void otherShopIs404() {
        CustomerCreateResponse b = register(shopB, "B고객", "22나0001");

        assertCode(() -> writer.lockCustomerForDeactivate(shopA, b.customerId()), ErrorCode.NOT_FOUND);
        assertCode(() -> writer.lockCustomerForActivate(shopA, b.customerId()), ErrorCode.NOT_FOUND);
        assertCode(() -> writer.lockCustomerForDelete(shopA, b.customerId()), ErrorCode.NOT_FOUND);
        assertCode(() -> writer.deleteCustomerWithVehicles(shopA, b.customerId()), ErrorCode.NOT_FOUND);
        assertCode(() -> writer.lockVehicleForDeactivate(shopA, b.vehicleId()), ErrorCode.NOT_FOUND);
        assertCode(() -> writer.lockVehicleForActivate(shopA, b.vehicleId()), ErrorCode.NOT_FOUND);
        assertCode(() -> writer.deactivateVehicle(shopA, b.vehicleId()), ErrorCode.NOT_FOUND);

        assertThat(jdbc.queryForObject("SELECT status FROM customer WHERE id = ?", String.class, b.customerId()))
            .isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("SELECT active FROM vehicle WHERE id = ?", Boolean.class, b.vehicleId())).isTrue();
    }
}
