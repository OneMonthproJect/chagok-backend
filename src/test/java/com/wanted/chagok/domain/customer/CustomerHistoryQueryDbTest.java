package com.wanted.chagok.domain.customer;

import static org.assertj.core.api.Assertions.assertThat;

import com.wanted.chagok.domain.contact.api.ContactReader;
import com.wanted.chagok.domain.maintenance.api.MaintenanceReader;
import com.wanted.chagok.domain.reservation.api.ReservationReader;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * 고객 삭제(API 45)의 "이력 있음" 판정에 쓰는 조회 3개 (04 F-CUS-10 K11): 정비 기록·예약(상태 무관)·연락 기록이 하나라도 있는지,
 * 그리고 다른 정비소 것은 세지 않는지(07 I-3). 빈 MySQL이 필요하다(./gradlew dbTest). 테스트 트랜잭션은 롤백한다.
 */
@Tag("db")
@SpringBootTest
@Transactional
class CustomerHistoryQueryDbTest {

    @Autowired
    private MaintenanceReader maintenance;

    @Autowired
    private ReservationReader reservation;

    @Autowired
    private ContactReader contact;

    @Autowired
    private JdbcTemplate jdbc;

    private long shopA;
    private long shopB;
    private long staffA;
    private long customerA;
    private long vehicleA;
    private long itemA;

    private long id() {
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    @BeforeEach
    void data() {
        jdbc.update("INSERT INTO shop (name, phone, status, created_at) VALUES ('A정비소', '02-000-0001', 'ACTIVE', NOW())");
        shopA = id();
        jdbc.update("INSERT INTO shop (name, phone, status, created_at) VALUES ('B정비소', '02-000-0002', 'ACTIVE', NOW())");
        shopB = id();
        jdbc.update("INSERT INTO staff (shop_id, login_id, password_hash, name, role, created_at) "
            + "VALUES (?, ?, 'x', '사장', 'OWNER', NOW())", shopA, "own-" + UUID.randomUUID().toString().substring(0, 8));
        staffA = id();
        jdbc.update("INSERT INTO customer (shop_id, name, phone, consent, created_at, updated_at) "
            + "VALUES (?, '김민수', '010-0000-0001', TRUE, NOW(), NOW())", shopA);
        customerA = id();
        jdbc.update("INSERT INTO vehicle (shop_id, customer_id, plate_number, model, created_at, updated_at) "
            + "VALUES (?, ?, '12가3456', 'K3', NOW(), NOW())", shopA, customerA);
        vehicleA = id();
        jdbc.update("INSERT INTO service_item (shop_id, code, name, cycle_months, cycle_km, active, sort_order, created_at) "
            + "VALUES (?, 'OIL', '엔진오일', 6, 10000, TRUE, 1, NOW())", shopA);
        itemA = id();
    }

    private void record(String type, String source) {
        jdbc.update("INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, "
            + "record_type, source, staff_id, created_at, updated_at) VALUES (?, ?, ?, ?, '2026-10-24', ?, ?, ?, NOW(), NOW())",
            shopA, vehicleA, itemA, UUID.randomUUID().toString(), type, source, staffA);
    }

    private void reservation(String status) {
        jdbc.update("INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, assignee_staff_id, "
            + "created_by_staff_id, created_at, updated_at) VALUES (?, ?, '2026-10-24 10:00:00', ?, ?, ?, NOW(), NOW())",
            shopA, vehicleA, status, staffA, staffA);
    }

    @Test
    @DisplayName("이력이 없으면 셋 다 false, 입력이 비어 있어도 false")
    void noHistory() {
        assertThat(maintenance.existsAnyRecord(shopA, List.of(vehicleA))).isFalse();
        assertThat(reservation.existsAnyReservation(shopA, List.of(vehicleA))).isFalse();
        assertThat(contact.existsAnyContact(shopA, customerA)).isFalse();
        assertThat(maintenance.existsAnyRecord(shopA, List.of())).isFalse();
        assertThat(reservation.existsAnyReservation(shopA, List.of())).isFalse();
    }

    @Test
    @DisplayName("K11 정비 기록: 점검·거절·외부 어느 것이든 하나면 true")
    void anyRecordType() {
        record("EXTERNAL", "CUSTOMER_STATEMENT");
        assertThat(maintenance.existsAnyRecord(shopA, List.of(vehicleA))).isTrue();
    }

    @Test
    @DisplayName("K11 예약: 취소·노쇼 등 상태와 무관하게 하나면 true")
    void anyReservationStatus() {
        reservation("CANCELED");
        assertThat(reservation.existsAnyReservation(shopA, List.of(vehicleA))).isTrue();
    }

    @Test
    @DisplayName("K11 예약: 노쇼만 있어도 true")
    void noShowReservation() {
        reservation("NO_SHOW");
        assertThat(reservation.existsAnyReservation(shopA, List.of(vehicleA))).isTrue();
    }

    @Test
    @DisplayName("K11 연락 기록: 오래된 것도 결과와 무관하게 true")
    void anyContact() {
        jdbc.update("INSERT INTO contact_log (shop_id, customer_id, result, memo, contacted_at, staff_id, created_at) "
            + "VALUES (?, ?, 'ABSENT', NULL, '2020-01-01 10:00:00', ?, NOW())", shopA, customerA, staffA);
        assertThat(contact.existsAnyContact(shopA, customerA)).isTrue();
    }

    @Test
    @DisplayName("I-3 다른 정비소 shopId로 물으면 우리 이력이 보이지 않는다")
    void otherShopSeesNothing() {
        record("REPLACE", "SHOP");
        reservation("RESERVED");
        jdbc.update("INSERT INTO contact_log (shop_id, customer_id, result, memo, contacted_at, staff_id, created_at) "
            + "VALUES (?, ?, 'CONTACTED', NULL, NOW(), ?, NOW())", shopA, customerA, staffA);

        jdbc.update("INSERT INTO customer (shop_id, name, phone, consent, created_at, updated_at) "
            + "VALUES (?, '이영희', '010-0000-0002', TRUE, NOW(), NOW())", shopB);
        long customerB = id();
        assertThat(contact.existsAnyContact(shopB, customerB)).isFalse();

        assertThat(maintenance.existsAnyRecord(shopB, List.of(vehicleA))).isFalse();
        assertThat(reservation.existsAnyReservation(shopB, List.of(vehicleA))).isFalse();
        assertThat(contact.existsAnyContact(shopB, customerA)).isFalse();
    }
}
