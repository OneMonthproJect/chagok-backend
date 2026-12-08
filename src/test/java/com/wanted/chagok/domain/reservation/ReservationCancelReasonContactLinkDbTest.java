package com.wanted.chagok.domain.reservation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.wanted.chagok.domain.reservation.dto.ReservationCreateRequest;
import com.wanted.chagok.domain.reservation.dto.ReservationCreateResponse;
import com.wanted.chagok.domain.reservation.service.ReservationService;
import com.wanted.chagok.global.config.ClockConfig;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.screen.stats.dto.ReportResponse;
import com.wanted.chagok.screen.stats.service.ReportService;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * P2-E2 3단계(V8) 실제 MySQL: 취소 사유 저장·CHECK, 「예약함」 연락 → 예약 연결(16 contactLogId)과 그 격리(다른 정비소 연락 id는 400),
 * 연락 하나에 예약 하나, 58 {@code cancelReasons}·{@code contactReservations}·R10. 테스트 트랜잭션은 롤백한다.
 */
@Tag("db")
@SpringBootTest
@Transactional
class ReservationCancelReasonContactLinkDbTest {

    private static final LocalDate TODAY = LocalDate.now(ClockConfig.SEOUL);

    @Autowired
    private ReservationService service;

    @Autowired
    private ReportService reportService;

    @Autowired
    private JdbcTemplate jdbc;

    private final String suffix = UUID.randomUUID().toString().substring(0, 8);

    private long shopA;
    private long staffA;
    private long customerA;
    private long vehicleA1;
    private long vehicleA2;
    private long otherCustomerVehicleA;
    private long contactReservedA;
    private long contactAbsentA;
    private long contactReservedB;

    @BeforeEach
    void data() {
        shopA = insert("INSERT INTO shop (name, phone, created_at) VALUES ('A정비소" + suffix + "', '02-000-0000', NOW())");
        long shopB = insert("INSERT INTO shop (name, phone, created_at) VALUES ('B정비소" + suffix + "', '02-000-0000', NOW())");
        staffA = insert("INSERT INTO staff (shop_id, login_id, password_hash, name, role, created_at) VALUES (" + shopA + ", 'c3a_" + suffix
            + "', 'x', '사장', 'OWNER', NOW())");
        long staffB = insert("INSERT INTO staff (shop_id, login_id, password_hash, name, role, created_at) VALUES (" + shopB + ", 'c3b_" + suffix
            + "', 'x', '사장', 'OWNER', NOW())");
        customerA = insert("INSERT INTO customer (shop_id, name, phone, consent, created_at, updated_at) VALUES (" + shopA
            + ", '김민수', '010-0000-0001', TRUE, NOW(), NOW())");
        long otherCustomerA = insert("INSERT INTO customer (shop_id, name, phone, consent, created_at, updated_at) VALUES (" + shopA
            + ", '이영희', '010-0000-0002', TRUE, NOW(), NOW())");
        long customerB = insert("INSERT INTO customer (shop_id, name, phone, consent, created_at, updated_at) VALUES (" + shopB
            + ", '박지영', '010-0000-0009', TRUE, NOW(), NOW())");
        vehicleA1 = insert("INSERT INTO vehicle (shop_id, customer_id, plate_number, created_at, updated_at) VALUES (" + shopA + ", " + customerA
            + ", 'c3-" + suffix + "-1', NOW(), NOW())");
        vehicleA2 = insert("INSERT INTO vehicle (shop_id, customer_id, plate_number, created_at, updated_at) VALUES (" + shopA + ", " + customerA
            + ", 'c3-" + suffix + "-2', NOW(), NOW())");
        otherCustomerVehicleA = insert("INSERT INTO vehicle (shop_id, customer_id, plate_number, created_at, updated_at) VALUES (" + shopA + ", "
            + otherCustomerA + ", 'c3-" + suffix + "-3', NOW(), NOW())");
        LocalDateTime yesterday = TODAY.minusDays(1).atTime(10, 0);
        contactReservedA = contact(shopA, customerA, "RESERVED", yesterday, staffA);
        contactAbsentA = contact(shopA, customerA, "ABSENT", yesterday.plusHours(1), staffA);
        contactReservedB = contact(shopB, customerB, "RESERVED", yesterday, staffB);
    }

    @Test
    @DisplayName("16 contactLogId: 「예약함」 연락과 연결되고, 같은 연락은 두 번 연결하지 못한다(400 contactLogId)")
    void linkOnce() {
        ReservationCreateResponse created = service.create(shopA, staffA,
            new ReservationCreateRequest(vehicleA1, TODAY.plusDays(2).atTime(10, 0), null, staffA, contactReservedA));

        Long linked = jdbc.queryForObject("SELECT contact_log_id FROM reservation WHERE id = ?", Long.class, created.reservationId());
        assertThat(linked).isEqualTo(contactReservedA);
        assertThatThrownBy(() -> service.create(shopA, staffA,
            new ReservationCreateRequest(vehicleA2, TODAY.plusDays(3).atTime(10, 0), null, staffA, contactReservedA)))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.fieldErrors().get(0).field()).isEqualTo("contactLogId"));
    }

    @Test
    @DisplayName("16 contactLogId 격리·조건: 다른 정비소 연락 id, 다른 고객의 연락, 「예약함」이 아닌 연락은 모두 400 contactLogId이고 예약은 생기지 않는다")
    void linkRejected() {
        LocalDateTime at = TODAY.plusDays(2).atTime(11, 0);
        long before = count();
        assertThatThrownBy(() -> service.create(shopA, staffA, new ReservationCreateRequest(vehicleA1, at, null, staffA, contactReservedB)))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.fieldErrors().get(0).reason()).isEqualTo("연락 기록을 찾을 수 없습니다."));
        assertThatThrownBy(() -> service.create(shopA, staffA,
            new ReservationCreateRequest(otherCustomerVehicleA, at, null, staffA, contactReservedA)))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.fieldErrors().get(0).reason()).isEqualTo("이 차량 고객의 연락 기록이 아닙니다."));
        assertThatThrownBy(() -> service.create(shopA, staffA, new ReservationCreateRequest(vehicleA1, at, null, staffA, contactAbsentA)))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.fieldErrors().get(0).reason()).isEqualTo("「예약함」 연락 기록만 연결할 수 있습니다."));
        assertThat(count()).isEqualTo(before);
    }

    @Test
    @DisplayName("20 취소 사유: 저장되고, 모르는 값은 400 cancelReason(예약 그대로), DB CHECK는 취소 아닌 예약의 사유를 막는다")
    void cancelReason() {
        // 정정(40)으로 취소에서 벗어나면 사유를 비우는 것은 ReservationCorrectionDbTest·ReservationCorrectionTest가 본다(BE3-2, 이 시험은 정정을 부르지 않음)
        ReservationCreateResponse created = service.create(shopA, staffA,
            new ReservationCreateRequest(vehicleA1, TODAY.plusDays(2).atTime(10, 0), null, staffA));
        long id = created.reservationId();

        assertThatThrownBy(() -> service.cancel(shopA, id, 0, "BAD"))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.fieldErrors().get(0).field()).isEqualTo("cancelReason"));
        assertThat(jdbc.queryForObject("SELECT status FROM reservation WHERE id = ?", String.class, id)).isEqualTo("RESERVED");

        service.cancel(shopA, id, 0, "DONE_ELSEWHERE");
        assertThat(jdbc.queryForObject("SELECT cancel_reason FROM reservation WHERE id = ?", String.class, id)).isEqualTo("DONE_ELSEWHERE");

        long reserved = insert("INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, assignee_staff_id, created_by_staff_id, created_at, "
            + "updated_at) VALUES (" + shopA + ", " + vehicleA2 + ", '" + TODAY.plusDays(5).atTime(9, 0) + "', 'RESERVED', " + staffA + ", " + staffA
            + ", NOW(), NOW())");
        // MySQL CHECK 위반(3819)은 Spring이 DataIntegrityViolationException으로 바꾸지 않는다 — 제약 이름으로 좁힌다
        assertThatThrownBy(() -> jdbc.update("UPDATE reservation SET cancel_reason = 'OTHER' WHERE id = ?", reserved))
            .isInstanceOf(DataAccessException.class)
            .hasMessageContaining("ck_reservation_cancel_reason");
    }

    @Test
    @DisplayName("58: cancelReasons는 기간 안 취소의 사유 구성(미입력 따로), contactReservations는 「예약함」 연락 중 연결된 것·대기, B 정비소 연락은 섞이지 않는다")
    void report() {
        ReservationCreateResponse linked = service.create(shopA, staffA,
            new ReservationCreateRequest(vehicleA1, TODAY.plusDays(2).atTime(10, 0), null, staffA, contactReservedA));
        long canceled = insert("INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, assignee_staff_id, created_by_staff_id, created_at, "
            + "updated_at, canceled_at, cancel_reason) VALUES (" + shopA + ", " + vehicleA2 + ", '" + TODAY.minusDays(2).atTime(9, 0) + "', 'CANCELED', "
            + staffA + ", " + staffA + ", NOW(), NOW(), NOW(), 'CUSTOMER_SCHEDULE')");
        insert("INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, assignee_staff_id, created_by_staff_id, created_at, updated_at) "
            + "VALUES (" + shopA + ", " + otherCustomerVehicleA + ", '" + TODAY.minusDays(3).atTime(9, 0) + "', 'CANCELED', " + staffA + ", " + staffA
            + ", NOW(), NOW())");

        ReportResponse report = reportService.report(shopA, TODAY.minusDays(6), TODAY.plusDays(6));

        assertThat(canceled).isPositive();
        assertThat(report.cancelReasons().canceled()).isEqualTo(2);
        assertThat(report.cancelReasons().recorded()).isEqualTo(1);
        assertThat(report.cancelReasons().notRecorded()).isEqualTo(1);
        assertThat(report.cancelReasons().byReason()).containsEntry("CUSTOMER_SCHEDULE", 1L).containsEntry("OTHER", 0L).hasSize(5);
        assertThat(report.contactReservations().reservedContacts()).isEqualTo(1); // A의 「예약함」 1건(B 연락 제외)
        assertThat(report.contactReservations().linked()).isEqualTo(1);
        assertThat(report.contactReservations().pending()).isEqualTo(1);
        assertThat(report.contactReservations().visited()).isZero();
        assertThat(linked.reservationId()).isPositive();
        assertThat(report.suggestions()).extracting(ReportResponse.Suggestion::id).doesNotContain("R10"); // 사유 1건 < 5
    }

    private long contact(long shopId, long customerId, String result, LocalDateTime at, long staffId) {
        jdbc.update("INSERT INTO contact_log (shop_id, customer_id, result, memo, contacted_at, staff_id, created_at) VALUES (?, ?, ?, NULL, ?, ?, NOW())",
            shopId, customerId, result, at, staffId);
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private long count() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM reservation WHERE shop_id = ?", Long.class, shopA);
    }

    private long insert(String sql) {
        jdbc.update(sql);
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }
}
