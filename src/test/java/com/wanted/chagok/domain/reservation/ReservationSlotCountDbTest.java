package com.wanted.chagok.domain.reservation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.wanted.chagok.domain.reservation.dto.ReservationCreateRequest;
import com.wanted.chagok.domain.reservation.dto.ReservationCreateResponse;
import com.wanted.chagok.domain.reservation.dto.ReservationResponse;
import com.wanted.chagok.domain.reservation.dto.ReservationUpdateRequest;
import com.wanted.chagok.domain.reservation.service.ReservationService;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.auth.StaffRole;
import com.wanted.chagok.global.config.ClockConfig;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;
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
 * 예약 소요 칸(D-21 개정 — PM 승인 chagok-docs#315 issuecomment-7467969729, 계약 chagok-docs#359, V9 {@code reservation.slot_count})을
 * 실제 표로 확인한다: 04 R33(범위·24:00) · R34(같은 담당 시간 겹침 409) · R35(끝 = 시작·다른 담당·다른 정비소는 통과) · R36(19 칸 수만 늘려 겹침),
 * 15·16·17·19 응답의 {@code slotCount}, 칸 수만 바꾸는 19. 앱 전체가 뜨므로 MySQL이 필요하다({@code ./gradlew dbTest}). 자료는 롤백한다.
 */
@Tag("db")
@SpringBootTest
@Transactional
class ReservationSlotCountDbTest {

    private static final LocalDate DAY = LocalDate.now(ClockConfig.SEOUL).plusDays(3);

    @Autowired
    private ReservationService service;

    @Autowired
    private JdbcTemplate jdbc;

    @PersistenceContext
    private EntityManager em;

    private final String suffix = UUID.randomUUID().toString().substring(0, 8);

    private long shopA;
    private long shopB;
    private long ownerA;
    private long mechanicA;
    private long ownerB;
    private long customerA;
    private long customerB;
    private int plate;

    @BeforeEach
    void data() {
        shopA = insertShop("A정비소" + suffix);
        shopB = insertShop("B정비소" + suffix);
        ownerA = insertStaff(shopA, "s_oa_" + suffix, "박사장", "OWNER");
        mechanicA = insertStaff(shopA, "s_ma_" + suffix, "김정비", "MECHANIC");
        ownerB = insertStaff(shopB, "s_ob_" + suffix, "이사장", "OWNER");
        customerA = insertCustomer(shopA, "김민수", "010-0000-0001");
        customerB = insertCustomer(shopB, "최고객", "010-0000-0002");
        com.wanted.chagok.global.auth.TestTermsAgreement.agreeAllOwners(jdbc);
        com.wanted.chagok.global.auth.TestShopProfile.completeAll(jdbc);
    }

    private ReservationCreateResponse create(int hour, int minute, long assigneeId, Integer slotCount) {
        long vehicle = insertVehicle(shopA, customerA, "77소" + suffix.substring(0, 4) + (plate++));
        return service.create(shopA, ownerA,
            new ReservationCreateRequest(vehicle, DAY.atTime(hour, minute), null, assigneeId, null, slotCount));
    }

    private ReservationResponse update(long reservationId, int version, LocalDateTime reservedAt, Integer slotCount) {
        LoginStaff owner = new LoginStaff(ownerA, shopA, StaffRole.OWNER);
        return service.update(owner, reservationId, new ReservationUpdateRequest(version, reservedAt, null, null, null, slotCount));
    }

    private static void assertConflictWith(Runnable action, long reservationId) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BusinessException.class, e -> {
            assertThat(e.code()).isEqualTo(ErrorCode.MECHANIC_SLOT_CONFLICT);
            assertThat(e.details()).isEqualTo(Map.of("reservationId", reservationId));
        });
    }

    private static void assertSlotCountInvalid(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BusinessException.class, e -> {
            assertThat(e.code()).isEqualTo(ErrorCode.INVALID_INPUT);
            assertThat(e.fieldErrors()).extracting(f -> f.field()).containsExactly("slotCount");
        });
    }

    @Test
    @DisplayName("16 칸 수를 저장하고(DB slot_count) 응답·15·17이 같은 값을 준다. 빼면 1칸")
    void storesAndReturnsSlotCount() {
        ReservationCreateResponse three = create(10, 0, mechanicA, 3);
        ReservationCreateResponse plain = create(14, 0, mechanicA, null);
        em.flush();
        em.clear();

        assertThat(three.slotCount()).isEqualTo(3);
        assertThat(plain.slotCount()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT slot_count FROM reservation WHERE id = ?", Integer.class, three.reservationId())).isEqualTo(3);
        assertThat(service.list(shopA, DAY, DAY).items()).extracting(i -> i.slotCount()).containsExactly(3, 1);
        assertThat(service.getOwnedDetail(shopA, three.reservationId()).slotCount()).isEqualTo(3);
    }

    @Test
    @DisplayName("R33 칸 수 0·5 → 400 slotCount, 23:30 2칸(24:00 넘김) → 400 slotCount, 22:00 4칸(24:00 정각) → 저장")
    void rangeAndMidnight() {
        assertSlotCountInvalid(() -> create(10, 0, mechanicA, 0));
        assertSlotCountInvalid(() -> create(10, 0, mechanicA, 5));
        assertSlotCountInvalid(() -> create(23, 30, mechanicA, 2));
        assertThat(create(22, 0, mechanicA, 4).slotCount()).isEqualTo(4);
    }

    @Test
    @DisplayName("R34 같은 담당 10:00 3칸(~11:30)이 있으면 10:30·11:00 1칸 → 409 + 10:00 예약 번호, 09:00 3칸(~10:30)도 409")
    void overlapConflicts() {
        long first = create(10, 0, mechanicA, 3).reservationId();

        assertConflictWith(() -> create(10, 30, mechanicA, null), first);
        assertConflictWith(() -> create(11, 0, mechanicA, null), first);
        assertConflictWith(() -> create(9, 0, mechanicA, 3), first);
    }

    @Test
    @DisplayName("R34 후보 조회 하한(시작 − 90분) 경계: 같은 담당 10:00 4칸(~12:00)이 있으면 11:30 1칸 → 409, 09:30 4칸(~11:30)만 있으면 11:30 통과")
    void lookbackBoundary() {
        long four = create(10, 0, mechanicA, 4).reservationId();
        assertConflictWith(() -> create(11, 30, mechanicA, null), four);

        create(9, 30, ownerA, 4);
        assertThat(create(11, 30, ownerA, null).reservationId()).isPositive();
    }

    @Test
    @DisplayName("R35 끝 = 시작(11:30·08:30 3칸~10:00)은 통과, 다른 담당 10:30 통과, 다른 정비소 같은 시각 통과")
    void touchingOtherAssigneeOtherShopAllowed() {
        create(10, 0, mechanicA, 3);

        assertThat(create(11, 30, mechanicA, null).reservationId()).isPositive();
        assertThat(create(8, 30, mechanicA, 3).reservationId()).isPositive();
        assertThat(create(10, 30, ownerA, null).reservationId()).isPositive();
        long vehicleB = insertVehicle(shopB, customerB, "88소" + suffix.substring(0, 4));
        assertThat(service.create(shopB, ownerB,
            new ReservationCreateRequest(vehicleB, DAY.atTime(10, 0), null, ownerB, null, 3)).reservationId()).isPositive();
    }

    @Test
    @DisplayName("R36 19로 칸 수만 늘려 같은 담당 다음 예약과 겹치면 409(칸 수·version 그대로), 맞닿게 늘리면 200 + 응답 slotCount")
    void updateSlotCountOnly() {
        ReservationCreateResponse a = create(10, 0, mechanicA, null);
        long next = create(11, 0, mechanicA, null).reservationId();

        ReservationResponse grown = update(a.reservationId(), a.version(), null, 2);
        assertThat(grown.slotCount()).isEqualTo(2);
        assertThat(grown.version()).isEqualTo(a.version() + 1);

        assertConflictWith(() -> update(a.reservationId(), grown.version(), null, 3), next);
        em.clear();
        Map<String, Object> row = jdbc.queryForMap("SELECT slot_count, version FROM reservation WHERE id = ?", a.reservationId());
        assertThat(((Number) row.get("slot_count")).intValue()).isEqualTo(2);
        assertThat(((Number) row.get("version")).intValue()).isEqualTo(grown.version());
    }

    @Test
    @DisplayName("19 같은 칸 수만 보내면 400 slotCount(R14), 일시만 23:00으로 옮겨 지금 3칸이 24:00을 넘으면 400 slotCount")
    void updateSameCountAndMidnight() {
        ReservationCreateResponse a = create(10, 0, mechanicA, 3);

        assertSlotCountInvalid(() -> update(a.reservationId(), a.version(), null, 3));
        assertSlotCountInvalid(() -> update(a.reservationId(), a.version(), DAY.atTime(23, 0), null));
    }

    private long insertShop(String name) {
        jdbc.update("INSERT INTO shop (name, phone, created_at) VALUES (?, ?, ?)", name, "02-000-0000", LocalDateTime.now());
        return lastInsertId();
    }

    private long insertStaff(long shopId, String loginId, String name, String role) {
        jdbc.update("INSERT INTO staff (shop_id, login_id, password_hash, name, role, created_at) VALUES (?, ?, ?, ?, ?, ?)",
            shopId, loginId, "x", name, role, LocalDateTime.now());
        return lastInsertId();
    }

    private long insertCustomer(long shopId, String name, String phone) {
        jdbc.update("INSERT INTO customer (shop_id, name, phone, consent, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?)",
            shopId, name, phone, true, LocalDateTime.now(), LocalDateTime.now());
        return lastInsertId();
    }

    private long insertVehicle(long shopId, long customerId, String plateNumber) {
        jdbc.update("INSERT INTO vehicle (shop_id, customer_id, plate_number, created_at, updated_at) VALUES (?, ?, ?, ?, ?)",
            shopId, customerId, plateNumber, LocalDateTime.now(), LocalDateTime.now());
        return lastInsertId();
    }

    private long lastInsertId() {
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }
}
