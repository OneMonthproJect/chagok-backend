package com.wanted.chagok.domain.reservation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wanted.chagok.domain.reservation.api.ReservationReader;
import com.wanted.chagok.domain.reservation.entity.Reservation;
import com.wanted.chagok.domain.reservation.repository.ReservationRepository;
import com.wanted.chagok.global.auth.TestJwts;
import com.wanted.chagok.global.config.ClockConfig;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/**
 * P2-B2a 노쇼 횟수 {@code noShowCount}(08 07·17, 계약 chagok-docs#323)를 실제 표(V1·V2)와 보안 필터로 확인한다.
 * 기간 경계(서울 오늘 − 12개월의 00:00, 당일 포함·전날 제외), {@code NO_SHOW}만 세기, 고객의 여러 차량 합산, 정비소 격리(X23).
 * 앱 전체가 뜨므로 MySQL이 필요하다({@code ./gradlew dbTest}). 데이터는 이 테스트가 넣고 롤백한다.
 * 오늘은 앱의 {@code Clock}이므로 행의 날짜는 테스트 안에서 같은 방식으로 구한다.
 */
@Tag("db")
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ReservationNoShowCountDbTest {

    private static final ZoneId SEOUL = ClockConfig.SEOUL;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ReservationRepository reservations;

    @Autowired
    private ReservationReader reservationReader;

    @PersistenceContext
    private EntityManager em;

    @Value("${chagok.jwt.secret}")
    private String secret;

    private final String suffix = UUID.randomUUID().toString().substring(0, 8);
    private final Instant later = Instant.now().plusSeconds(3_600);
    /** 노쇼를 세기 시작하는 날(서울 오늘 − 12개월). */
    private final LocalDate windowStart = LocalDate.now(SEOUL).minusMonths(12);

    private long shopA;
    private long shopB;
    private long ownerA;
    private long ownerB;
    private long customerA;
    private long customerB;
    private long vehicleA1;
    private long vehicleA2;
    private long vehicleB;

    @BeforeEach
    void data() {
        shopA = insertShop("A정비소" + suffix);
        shopB = insertShop("B정비소" + suffix);
        ownerA = insertStaff(shopA, "t_oa_" + suffix, "박사장", "OWNER");
        ownerB = insertStaff(shopB, "t_ob_" + suffix, "타사장", "OWNER");
        customerA = insertCustomer(shopA, "김민수", "010-0000-0001");
        customerB = insertCustomer(shopB, "박지영", "010-0000-0009");
        vehicleA1 = insertVehicle(shopA, customerA, "12가0001");
        vehicleA2 = insertVehicle(shopA, customerA, "12가0002");
        vehicleB = insertVehicle(shopB, customerB, "99나0009");
        com.wanted.chagok.global.auth.TestTermsAgreement.agreeAllOwners(jdbc);
        com.wanted.chagok.global.auth.TestShopProfile.completeAll(jdbc);
    }

    private String token(long staffId, long shopId) {
        return "Bearer " + TestJwts.sign(secret, TestJwts.staff(staffId, shopId, "OWNER", later));
    }

    private LocalDateTime at(LocalDate day, int hour, int minute) {
        return day.atTime(hour, minute);
    }

    @Test
    @DisplayName("기간 경계: 기준일 00:00은 포함, 그 전날 23:30은 제외. NO_SHOW만 센다(취소·완료·예약·진행중 제외)")
    void windowBoundaryAndStatusOnly() {
        insertReservation(shopA, vehicleA1, at(windowStart.minusDays(1), 23, 30), "NO_SHOW", ownerA); // 기간 밖
        insertReservation(shopA, vehicleA1, at(windowStart, 0, 0), "NO_SHOW", ownerA); // 첫날 00:00 포함
        insertReservation(shopA, vehicleA1, at(LocalDate.now(SEOUL).minusDays(3), 10, 0), "NO_SHOW", ownerA);
        insertReservation(shopA, vehicleA1, at(LocalDate.now(SEOUL).minusDays(4), 10, 0), "CANCELED", ownerA);
        insertReservation(shopA, vehicleA1, at(LocalDate.now(SEOUL).minusDays(5), 10, 0), "COMPLETED", ownerA);
        insertReservation(shopA, vehicleA1, at(LocalDate.now(SEOUL).minusDays(6), 10, 0), "RESERVED", ownerA);

        assertThat(reservationReader.countRecentNoShows(shopA, List.of(vehicleA1))).isEqualTo(2);
    }

    @Test
    @DisplayName("고객 단위: 같은 고객의 여러 차량 노쇼를 합친다. 차량 묶음이 비면 0")
    void sumsAcrossVehicles() {
        insertReservation(shopA, vehicleA1, at(LocalDate.now(SEOUL).minusDays(10), 10, 0), "NO_SHOW", ownerA);
        insertReservation(shopA, vehicleA2, at(LocalDate.now(SEOUL).minusDays(20), 10, 0), "NO_SHOW", ownerA);
        insertReservation(shopA, vehicleA2, at(LocalDate.now(SEOUL).minusDays(30), 10, 0), "NO_SHOW", ownerA);

        assertThat(reservationReader.countRecentNoShows(shopA, List.of(vehicleA1, vehicleA2))).isEqualTo(3);
        assertThat(reservationReader.countRecentNoShows(shopA, List.of(vehicleA1))).isEqualTo(1);
        assertThat(reservationReader.countRecentNoShows(shopA, List.of())).isZero();
    }

    @Test
    @DisplayName("격리(X23): 정비소 조건이 있어야 센다 — A 정비소로 B의 차량을 물으면 0이고, B의 노쇼는 A의 값에 섞이지 않는다")
    void shopIsolation() {
        insertReservation(shopA, vehicleA1, at(LocalDate.now(SEOUL).minusDays(10), 10, 0), "NO_SHOW", ownerA);
        insertReservation(shopB, vehicleB, at(LocalDate.now(SEOUL).minusDays(10), 10, 0), "NO_SHOW", ownerB);
        insertReservation(shopB, vehicleB, at(LocalDate.now(SEOUL).minusDays(11), 10, 0), "NO_SHOW", ownerB);

        assertThat(reservationReader.countRecentNoShows(shopA, List.of(vehicleB))).isZero();
        assertThat(reservationReader.countRecentNoShows(shopA, List.of(vehicleA1, vehicleB))).isEqualTo(1);
        assertThat(reservationReader.countRecentNoShows(shopB, List.of(vehicleB))).isEqualTo(2);
    }

    @Test
    @DisplayName("07 고객 상세: noShowCount가 항상 있고(0 포함), 두 차량을 합치며, 남의 정비소 고객은 404")
    void customerDetailCarriesNoShowCount() throws Exception {
        mvc.perform(get("/api/customers/" + customerA).header("Authorization", token(ownerA, shopA)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.noShowCount").value(0));

        insertReservation(shopA, vehicleA1, at(LocalDate.now(SEOUL).minusDays(10), 10, 0), "NO_SHOW", ownerA);
        insertReservation(shopA, vehicleA2, at(LocalDate.now(SEOUL).minusDays(20), 10, 0), "NO_SHOW", ownerA);
        insertReservation(shopB, vehicleB, at(LocalDate.now(SEOUL).minusDays(10), 10, 0), "NO_SHOW", ownerB);

        mvc.perform(get("/api/customers/" + customerA).header("Authorization", token(ownerA, shopA)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.noShowCount").value(2));
        mvc.perform(get("/api/customers/" + customerB).header("Authorization", token(ownerA, shopA)))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/customers/" + customerB).header("Authorization", token(ownerB, shopB)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.noShowCount").value(1));
    }

    @Test
    @DisplayName("17 예약 상세 패널: customer.noShowCount가 그 고객의 모든 차량 합이고, 남의 정비소 예약은 404")
    void panelCarriesNoShowCount() throws Exception {
        long reservationId = insertReservation(shopA, vehicleA1, at(LocalDate.now(SEOUL).plusDays(2), 10, 0), "RESERVED", ownerA);
        insertReservation(shopA, vehicleA1, at(LocalDate.now(SEOUL).minusDays(10), 10, 0), "NO_SHOW", ownerA);
        insertReservation(shopA, vehicleA2, at(LocalDate.now(SEOUL).minusDays(20), 10, 0), "NO_SHOW", ownerA);
        insertReservation(shopB, vehicleB, at(LocalDate.now(SEOUL).minusDays(10), 10, 0), "NO_SHOW", ownerB);

        mvc.perform(get("/api/reservations/" + reservationId + "/panel").header("Authorization", token(ownerA, shopA)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.customer.customerId").value(customerA))
            .andExpect(jsonPath("$.data.customer.noShowCount").value(2));
        mvc.perform(get("/api/reservations/" + reservationId + "/panel").header("Authorization", token(ownerB, shopB)))
            .andExpect(status().isNotFound());
    }

    // ------------------------------------------------------------------ 데이터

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

    private long insertVehicle(long shopId, long customerId, String plate) {
        jdbc.update("INSERT INTO vehicle (shop_id, customer_id, plate_number, created_at, updated_at) VALUES (?, ?, ?, ?, ?)",
            shopId, customerId, plate, LocalDateTime.now(), LocalDateTime.now());
        return lastInsertId();
    }

    /**
     * 시각이 들어가는 예약 행은 앱과 같은 방식(Hibernate)으로 저장한다(JdbcTemplate으로 넣으면 JVM 시간대로 해석되어 어긋난다).
     * 상태만 바꾸는 UPDATE는 JdbcTemplate을 쓴다({@code NO_SHOW}는 V2 CHECK가 허용한다).
     */
    private long insertReservation(long shopId, long vehicleId, LocalDateTime at, String status, long staffId) {
        Reservation saved = reservations.saveAndFlush(Reservation.register(shopId, vehicleId, at, false, null, staffId));
        if (!"RESERVED".equals(status)) {
            jdbc.update("UPDATE reservation SET status = ? WHERE id = ?", status, saved.getId());
            em.clear();
        }
        return saved.getId();
    }

    private long lastInsertId() {
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }
}
