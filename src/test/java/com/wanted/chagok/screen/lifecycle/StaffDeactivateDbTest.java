package com.wanted.chagok.screen.lifecycle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.wanted.chagok.domain.reservation.entity.Reservation;
import com.wanted.chagok.domain.reservation.repository.ReservationRepository;
import com.wanted.chagok.global.auth.TestJwts;
import com.wanted.chagok.global.auth.TestShopProfile;
import com.wanted.chagok.global.auth.TestTermsAgreement;
import com.wanted.chagok.global.config.ClockConfig;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/**
 * 정비사 비활성화(API 50)와 그 효과를 실제 보안 필터·MySQL로 확인한다 (04 F-STF-01, K10·L14, 08 0.6 2번·X15·X16·X19). 같은 토큰이 비활성화
 * 전후로 다르게 응답하는지, 담당 유효 예약이 막는지, 36·16·15에 어떻게 보이는지를 본다. 앱 전체가 뜨므로 MySQL이 필요하다({@code ./gradlew dbTest}).
 * 정비소·계정·고객·차량·예약은 이 테스트가 넣고 롤백한다. 동시성은 {@code StaffDeactivateConcurrencyDbTest}.
 */
@Tag("db")
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class StaffDeactivateDbTest {

    private static final String PASSWORD = "Temp#1234";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ReservationRepository reservations;

    @Autowired
    private PasswordEncoder encoder;

    @PersistenceContext
    private EntityManager em;

    @Value("${chagok.jwt.secret}")
    private String secret;

    private final String suffix = UUID.randomUUID().toString().substring(0, 8);
    private final LocalDate today = LocalDate.now(ClockConfig.SEOUL);
    private long shopA;
    private long shopB;
    private long ownerA;
    private long mechanicA;
    private long mechanicA2;
    private long mechanicB;
    private String mechanicLoginId;
    private long vehicleA;

    @BeforeEach
    void data() {
        shopA = insertShop("A정비소" + suffix);
        shopB = insertShop("B정비소" + suffix);
        ownerA = insertStaff(shopA, "oa_" + suffix, "박사장", "OWNER");
        mechanicLoginId = "ma_" + suffix;
        mechanicA = insertStaff(shopA, mechanicLoginId, "김정비", "MECHANIC");
        mechanicA2 = insertStaff(shopA, "mb_" + suffix, "이정비", "MECHANIC");
        mechanicB = insertStaff(shopB, "mc_" + suffix, "타정비소사람", "MECHANIC");
        insertStaff(shopB, "ob_" + suffix, "최사장", "OWNER");
        jdbc.update("INSERT INTO customer (shop_id, name, phone, consent, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?)",
            shopA, "김민수", "010-0000-0001", true, LocalDateTime.now(), LocalDateTime.now());
        long customer = lastInsertId();
        jdbc.update("INSERT INTO vehicle (shop_id, customer_id, plate_number, created_at, updated_at) VALUES (?, ?, ?, ?, ?)",
            shopA, customer, "12가" + suffix.substring(0, 4), LocalDateTime.now(), LocalDateTime.now());
        vehicleA = lastInsertId();
        TestTermsAgreement.agreeAllOwners(jdbc);
        TestShopProfile.completeAll(jdbc);
    }

    @Test
    @DisplayName("K10·L14·X19: 담당 유효 예약이 있으면 409, 정리하면 비활성화되고 받아 둔 토큰은 다음 요청부터 403 ACCOUNT_INACTIVE(03 포함), 다른 계정은 영향 없음")
    void deactivateFlow() throws Exception {
        String mechanicToken = login(mechanicLoginId);
        String owner = token(ownerA, shopA, "OWNER");
        mvc.perform(get("/api/items").header("Authorization", mechanicToken)).andExpect(status().isOk());

        long reservation = reserve(vehicleA, today.plusDays(1).atTime(10, 0), mechanicA);
        mvc.perform(post("/api/staff/" + mechanicA + "/deactivate").header("Authorization", owner))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("HAS_ACTIVE_RESERVATION"))
            .andExpect(jsonPath("$.error.details.reservationId").value(reservation));
        assertThat(active(mechanicA)).isTrue();

        setStatus(reservation, "CANCELED");
        mvc.perform(post("/api/staff/" + mechanicA + "/deactivate").header("Authorization", owner))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.staffId").value(mechanicA))
            .andExpect(jsonPath("$.data.active").value(false));
        assertThat(active(mechanicA)).isFalse();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM staff WHERE shop_id = ?", Long.class, shopA)).isEqualTo(3L);

        // 비활성화 전에 받은 같은 토큰: 03 포함 모두 403 ACCOUNT_INACTIVE
        for (String path : new String[] {"/api/items", "/api/me"}) {
            mvc.perform(get(path).header("Authorization", mechanicToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("ACCOUNT_INACTIVE"));
        }
        mvc.perform(get("/api/items").header("Authorization", token(mechanicA2, shopA, "MECHANIC"))).andExpect(status().isOk());
        mvc.perform(get("/api/items").header("Authorization", owner)).andExpect(status().isOk());

        // 재로그인 거부, 36에서 빠짐, 다시 불러도 409 INVALID_STATUS_TRANSITION(K19, 멱등 아님)
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"loginId\":\"" + mechanicLoginId + "\",\"password\":\"" + PASSWORD + "\"}"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error.code").value("ACCOUNT_INACTIVE"));
        mvc.perform(get("/api/staff/assignees").header("Authorization", owner))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items.length()").value(2))
            .andExpect(jsonPath("$.data.items[?(@.staffId==" + mechanicA + ")]").isEmpty());
        mvc.perform(post("/api/staff/" + mechanicA + "/deactivate").header("Authorization", owner))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("INVALID_STATUS_TRANSITION"));
        assertThat(active(mechanicA)).isFalse();
    }

    @Test
    @DisplayName("K10: 진행중 예약은 날짜와 무관하게 막고, 지난 RESERVED·완료·취소·노쇼는 막지 않는다")
    void onlyActiveReservationsBlock() throws Exception {
        String owner = token(ownerA, shopA, "OWNER");
        reserve(vehicleA, today.minusDays(2).atTime(10, 0), mechanicA2);
        long done = reserve(vehicleA, today.plusDays(2).atTime(10, 0), mechanicA2);
        setStatus(done, "COMPLETED");
        long noShow = reserve(vehicleA, today.plusDays(3).atTime(10, 0), mechanicA2);
        setStatus(noShow, "NO_SHOW");
        long canceled = reserve(vehicleA, today.plusDays(4).atTime(10, 0), mechanicA2);
        setStatus(canceled, "CANCELED");
        long progress = reserve(vehicleA, today.minusDays(1).atTime(9, 0), mechanicA2);
        setStatus(progress, "IN_PROGRESS");

        mvc.perform(post("/api/staff/" + mechanicA2 + "/deactivate").header("Authorization", owner))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.details.reservationId").value(progress));

        setStatus(progress, "COMPLETED");
        mvc.perform(post("/api/staff/" + mechanicA2 + "/deactivate").header("Authorization", owner)).andExpect(status().isOk());
    }

    @Test
    @DisplayName("X15·X16·역할: 남의 정비소 정비사 404(그대로), 사장 계정 400, 정비사 토큰 403, 서비스 관리자 토큰 403")
    void rejections() throws Exception {
        String owner = token(ownerA, shopA, "OWNER");
        mvc.perform(post("/api/staff/" + mechanicB + "/deactivate").header("Authorization", owner))
            .andExpect(status().isNotFound());
        assertThat(active(mechanicB)).isTrue();
        mvc.perform(post("/api/staff/999999999/deactivate").header("Authorization", owner)).andExpect(status().isNotFound());

        mvc.perform(post("/api/staff/" + ownerA + "/deactivate").header("Authorization", owner))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("staffId"));
        assertThat(active(ownerA)).isTrue();

        mvc.perform(post("/api/staff/" + mechanicA2 + "/deactivate").header("Authorization", token(mechanicA, shopA, "MECHANIC")))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
        mvc.perform(post("/api/staff/" + mechanicA2 + "/deactivate")
                .header("Authorization", "Bearer " + TestJwts.sign(secret, TestJwts.admin(1, Instant.now().plusSeconds(3_600)))))
            .andExpect(status().isForbidden());
        assertThat(active(mechanicA2)).isTrue();
    }

    @Test
    @DisplayName("0.6 순서: 비활성 정비사가 사장 전용 API를 불러도 FORBIDDEN이 아니라 ACCOUNT_INACTIVE, 임시 비밀번호가 겹쳐도 ACCOUNT_INACTIVE가 먼저")
    void inactiveComesBeforeRoleAndPasswordChange() throws Exception {
        jdbc.update("UPDATE staff SET active = FALSE, password_change_required = TRUE WHERE id = ?", mechanicA);

        mvc.perform(post("/api/staff/" + mechanicA2 + "/deactivate").header("Authorization", token(mechanicA, shopA, "MECHANIC")))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error.code").value("ACCOUNT_INACTIVE"));
        mvc.perform(post("/api/me/password").header("Authorization", token(mechanicA, shopA, "MECHANIC"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"" + PASSWORD + "\",\"newPassword\":\"NewPass#99\"}"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error.code").value("ACCOUNT_INACTIVE"));
    }

    @Test
    @DisplayName("16: 비활성 정비사를 담당으로 보내면 없는 id와 같은 400(assigneeId, X13). 15: 과거 예약의 담당 이름은 그대로 보인다")
    void inactiveAssigneeIsRejectedButHistoryKeepsName() throws Exception {
        long past = reserve(vehicleA, today.minusDays(3).atTime(10, 0), mechanicA);
        setStatus(past, "CANCELED");
        jdbc.update("UPDATE staff SET active = FALSE WHERE id = ?", mechanicA);
        String owner = token(ownerA, shopA, "OWNER");

        mvc.perform(post("/api/reservations").header("Authorization", owner).contentType(MediaType.APPLICATION_JSON)
                .content("{\"vehicleId\":" + vehicleA + ",\"reservedAt\":\"" + today.plusDays(5).atTime(10, 0)
                    + "\",\"assigneeId\":" + mechanicA + "}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("assigneeId"));

        mvc.perform(get("/api/reservations").param("from", today.minusDays(3).toString()).param("to", today.minusDays(3).toString())
                .header("Authorization", owner))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items[0].assignee.name").value("김정비"));
    }

    // ---- helpers ----

    private String token(long staffId, long shopId, String role) {
        return "Bearer " + TestJwts.sign(secret, TestJwts.staff(staffId, shopId, role, Instant.now().plusSeconds(3_600)));
    }

    private String login(String loginId) throws Exception {
        String body = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"loginId\":\"" + loginId + "\",\"password\":\"" + PASSWORD + "\"}"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return "Bearer " + JsonPath.<String>read(body, "$.data.accessToken");
    }

    private boolean active(long staffId) {
        em.flush(); // 같은 트랜잭션이라 영속성 컨텍스트의 변경을 먼저 DB로 내보낸 뒤 JDBC로 읽는다
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT active FROM staff WHERE id = ?", Boolean.class, staffId));
    }

    /** 시각이 들어가는 예약 행은 앱과 같은 방식(Hibernate)으로 저장한다(JVM 시간대 차이 방지). */
    private long reserve(long vehicleId, LocalDateTime at, long assignee) {
        Reservation saved = reservations.saveAndFlush(Reservation.register(shopA, vehicleId, at, false, null, assignee, ownerA));
        return saved.getId();
    }

    private void setStatus(long reservationId, String status) {
        jdbc.update("UPDATE reservation SET status = ? WHERE id = ?", status, reservationId);
        em.clear();
    }

    private long insertShop(String name) {
        jdbc.update("INSERT INTO shop (name, phone, created_at) VALUES (?, ?, ?)", name, "02-000-0000", LocalDateTime.now());
        return lastInsertId();
    }

    private long insertStaff(long shop, String loginId, String name, String role) {
        jdbc.update("INSERT INTO staff (shop_id, login_id, password_hash, name, role, created_at) VALUES (?, ?, ?, ?, ?, ?)",
            shop, loginId, encoder.encode(PASSWORD), name, role, LocalDateTime.now());
        return lastInsertId();
    }

    private long lastInsertId() {
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }
}
