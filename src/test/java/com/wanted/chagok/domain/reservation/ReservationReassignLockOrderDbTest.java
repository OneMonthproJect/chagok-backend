package com.wanted.chagok.domain.reservation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.jayway.jsonpath.JsonPath;
import com.wanted.chagok.domain.reservation.entity.Reservation;
import com.wanted.chagok.domain.reservation.repository.ReservationRepository;
import com.wanted.chagok.global.auth.TestJwts;
import com.wanted.chagok.global.auth.TestShopProfile;
import com.wanted.chagok.global.auth.TestTermsAgreement;
import com.wanted.chagok.global.config.ClockConfig;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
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
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * chagok-backend#312 DL-1: 19 재배정(담당만) · 16 등록 · 70 운영시간 저장이 겹쳐도 교착(MySQL 1213 → 500)이 나지 않는지 실제 MySQL에서 본다.
 *
 * <p>수정 전 순환(InnoDB 교착 덤프로 확인): 담당만 바꾸는 19는 정비소 공유 잠금 없이 직원 행 X를 잡은 뒤, 이력 INSERT의 정비소 FK 확인(S)을 기다린다.
 * 16은 정비소 S를 잡은 채 같은 직원 X를 기다리고, 70은 정비소 X를 기다린다. InnoDB는 대기 중인 X(70) 뒤에 온 S(19)도 기다리게 하므로
 * 19 → 70 → 16 → 19가 된다. 수정 뒤 19는 직원을 잠그기 전에 16과 같이 정비소 S를 먼저 잡는다(차량 → 고객 → 정비소 S → 직원).
 *
 * <p>순서를 {@code Thread.sleep} 대신 잠금으로 맞춘다: 별도 연결이 19의 예약 행을 {@code FOR UPDATE}로 쥐면 19는 직원 잠금을 잡은 채 예약 UPDATE에서
 * 멈춘다. 그 상태에서 16·70이 차례로 잠금 대기에 들어간 것을 {@code information_schema.PROCESSLIST}로 확인한 뒤(같은 계정 연결은 PROCESS 권한 없이 보인다,
 * CI 계정 포함) 예약 행을 놓는다. 수정 전에는 매 라운드 교착이 생기고, 수정 뒤에는 세 요청이 모두 200이다.
 *
 * <p>커밋된 데이터가 필요해 트랜잭션 롤백을 쓰지 않고 {@code @AfterEach}에서 지운다.
 */
@Tag("db")
@SpringBootTest
@AutoConfigureMockMvc
class ReservationReassignLockOrderDbTest {

    private static final int ROUNDS = 3;
    private static final long WAIT_SECONDS = 20;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private ReservationRepository reservations;

    @Value("${chagok.jwt.secret}")
    private String secret;

    private final String suffix = UUID.randomUUID().toString().substring(0, 8);
    private final LocalDate today = LocalDate.now(ClockConfig.SEOUL);

    private long shopId;
    private long ownerId;
    private long mechanicId;
    private int vehicleSeq;

    @BeforeEach
    void data() throws Exception {
        shopId = insertAndGetId("INSERT INTO shop (name, phone, created_at) VALUES (?, ?, ?)", "잠금순서" + suffix, "02-000-0000", LocalDateTime.now());
        ownerId = insertAndGetId("INSERT INTO staff (shop_id, login_id, password_hash, name, role, created_at) VALUES (?, ?, ?, ?, ?, ?)",
            shopId, "t_lo_" + suffix, "x", "사장", "OWNER", LocalDateTime.now());
        mechanicId = insertAndGetId("INSERT INTO staff (shop_id, login_id, password_hash, name, role, created_at) VALUES (?, ?, ?, ?, ?, ?)",
            shopId, "t_lo2_" + suffix, "x", "정비사", "MECHANIC", LocalDateTime.now());
        TestTermsAgreement.agreeShop(jdbc, shopId);
        TestShopProfile.complete(jdbc, shopId);
        // 운영시간을 한 번 저장해 둔다(매일 09:00~19:00). 라운드의 70은 같은 값을 그때의 version으로 다시 저장한다
        assertThat(send(ownerId, "OWNER", put("/api/shop/business-hours"), hoursBody()).status()).isEqualTo(200);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM reservation_revision WHERE shop_id = ?", shopId);
        jdbc.update("DELETE FROM reservation_item WHERE shop_id = ?", shopId);
        jdbc.update("DELETE FROM reservation WHERE shop_id = ?", shopId);
        jdbc.update("DELETE FROM vehicle WHERE shop_id = ?", shopId);
        jdbc.update("DELETE FROM customer_consent_history WHERE shop_id = ?", shopId);
        jdbc.update("DELETE FROM customer WHERE shop_id = ?", shopId);
        jdbc.update("DELETE FROM shop_change_log WHERE shop_id = ?", shopId);
        jdbc.update("DELETE FROM shop_business_hours WHERE shop_id = ?", shopId);
        jdbc.update("DELETE FROM terms_agreement WHERE shop_id = ?", shopId);
        jdbc.update("DELETE FROM staff WHERE shop_id = ?", shopId);
        jdbc.update("DELETE FROM shop WHERE id = ?", shopId);
    }

    @Test
    @DisplayName("DL-1 19 담당만 변경(사장에게) · 16 등록(사장 담당) · 70 운영시간 저장이 겹쳐도 교착 없이 셋 다 200, 재배정·등록·운영시간이 모두 반영")
    void reassignCreateAndHoursDoNotDeadlock() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            long reassignVehicle = newVehicle();
            long createVehicle = newVehicle();
            LocalDateTime at = today.plusDays(9 + round).atTime(10, 0);
            long reservationId = reservations.saveAndFlush(
                Reservation.register(shopId, reassignVehicle, at, false, null, mechanicId)).getId();
            int hoursVersion = jdbc.queryForObject("SELECT hours_version FROM shop WHERE id = ?", Integer.class, shopId);

            ExecutorService pool = Executors.newFixedThreadPool(3);
            Outcome reassign;
            Outcome create;
            Outcome hours;
            try (Connection holder = dataSource.getConnection()) {
                holder.setAutoCommit(false);
                try (PreparedStatement ps = holder.prepareStatement("SELECT id FROM reservation WHERE id = ? FOR UPDATE")) {
                    ps.setLong(1, reservationId);
                    ps.executeQuery().close();
                }
                // ① 19: 직원 행(사장·정비사)을 잠근 뒤 예약 UPDATE에서 멈춘다
                Future<Outcome> f19 = pool.submit(() -> send(ownerId, "OWNER", patch("/api/reservations/" + reservationId),
                    "{\"version\":0,\"assigneeId\":" + ownerId + ",\"reassignReason\":\"잠금 순서 시험\"}"));
                awaitRunning("update reservation set", 1);
                // ② 16: 사장을 담당으로 — 사장 직원 행을 기다린다(수정 전에는 정비소 S를 쥔 채로)
                Future<Outcome> f16 = pool.submit(() -> send(ownerId, "OWNER", post("/api/reservations"),
                    "{\"vehicleId\":" + createVehicle + ",\"reservedAt\":\"" + at.plusHours(3) + "\",\"assigneeId\":" + ownerId + "}"));
                awaitRunning("from staff%for update", 1);
                // ③ 70: 정비소 행 X를 기다린다
                Future<Outcome> f70 = pool.submit(() -> send(ownerId, "OWNER", put("/api/shop/business-hours"),
                    hoursBody().replace("\"version\":0", "\"version\":" + hoursVersion)));
                awaitRunning("from shop%for update", 1);
                holder.commit();
                reassign = f19.get(60, TimeUnit.SECONDS);
                create = f16.get(60, TimeUnit.SECONDS);
                hours = f70.get(60, TimeUnit.SECONDS);
            } finally {
                // 실패해 holder가 먼저 닫혀도 이미 보낸 요청이 끝난 뒤 정리(@AfterEach)가 돌게 기다린다
                pool.shutdown();
                if (!pool.awaitTermination(60, TimeUnit.SECONDS)) {
                    pool.shutdownNow();
                }
            }

            assertThat(reassign.status()).as("라운드 %d 19: 교착 희생이면 500 (%s)", round, reassign).isEqualTo(200);
            assertThat(create.status()).as("라운드 %d 16 (%s)", round, create).isEqualTo(200);
            assertThat(hours.status()).as("라운드 %d 70 (%s)", round, hours).isEqualTo(200);
            assertThat(jdbc.queryForObject("SELECT assignee_staff_id FROM reservation WHERE id = ?", Long.class, reservationId))
                .as("라운드 %d: 재배정 반영", round).isEqualTo(ownerId);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM reservation_revision WHERE reservation_id = ?", Integer.class, reservationId))
                .as("라운드 %d: 재배정 이력 1건", round).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM reservation WHERE vehicle_id = ? AND status = 'RESERVED'", Integer.class, createVehicle))
                .as("라운드 %d: 등록 1건", round).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT hours_version FROM shop WHERE id = ?", Integer.class, shopId))
                .as("라운드 %d: 운영시간 저장 반영", round).isEqualTo(hoursVersion + 1);
        }
    }

    // ------------------------------------------------------------------ helpers

    private static String hoursBody() {
        StringBuilder days = new StringBuilder();
        for (String day : new String[] {"MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY"}) {
            if (!days.isEmpty()) {
                days.append(',');
            }
            days.append("{\"weekday\":\"").append(day).append("\",\"closed\":false,\"openTime\":\"09:00\",\"closeTime\":\"19:00\"}");
        }
        return "{\"weekdays\":[" + days + "],\"version\":0}";
    }

    /**
     * 다른 연결에서 {@code sqlFragment}가 든 문장이 {@code count}개 이상 실행 중(= 잠금 앞에서 대기)이 될 때까지 기다린다.
     * PROCESSLIST는 같은 계정의 연결을 PROCESS 권한 없이 보여 준다. 시간 안에 안 되면 경합이 생기지 않은 것이라 실패시킨다(거짓 통과 방지).
     */
    private void awaitRunning(String sqlFragment, int count) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        int seen = 0;
        while (System.nanoTime() < deadline) {
            Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.PROCESSLIST "
                    + "WHERE ID <> CONNECTION_ID() AND COMMAND = 'Query' AND LOWER(INFO) LIKE ?",
                Integer.class, "%" + sqlFragment.toLowerCase(Locale.ROOT) + "%");
            seen = n == null ? 0 : n;
            if (seen >= count) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("잠금 대기 문장이 " + count + "개가 되지 않음 (" + sqlFragment + ", 마지막 " + seen + ") — 경합이 생기지 않았다");
    }

    /** 차량마다 고객을 따로 둔다 — 같은 고객이면 16이 고객 행 잠금에서 먼저 멈춰 정비소 S를 잡지 못해 순환이 생기지 않는다. */
    private long newVehicle() {
        long owner = insertAndGetId("INSERT INTO customer (shop_id, name, phone, consent, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?)",
            shopId, "잠금고객" + (vehicleSeq + 1), "010-0000-0000", true, LocalDateTime.now(), LocalDateTime.now());
        return insertAndGetId("INSERT INTO vehicle (shop_id, customer_id, plate_number, created_at, updated_at) VALUES (?, ?, ?, ?, ?)",
            shopId, owner, "LO" + suffix + (++vehicleSeq), LocalDateTime.now(), LocalDateTime.now());
    }

    private record Outcome(int status, String code) {
    }

    private Outcome send(long asStaffId, String role, MockHttpServletRequestBuilder request, String body) throws Exception {
        String token = "Bearer " + TestJwts.sign(secret, TestJwts.staff(asStaffId, shopId, role, Instant.now().plusSeconds(3600)));
        var response = mvc.perform(request.header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(body))
            .andReturn().getResponse();
        String json = response.getContentAsString(StandardCharsets.UTF_8);
        String code = response.getStatus() == 200 ? null : JsonPath.<String>read(json, "$.error.code");
        return new Outcome(response.getStatus(), code);
    }

    private long insertAndGetId(String sql, Object... args) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            for (int i = 0; i < args.length; i++) {
                ps.setObject(i + 1, args[i]);
            }
            return ps;
        }, keys);
        return keys.getKey().longValue();
    }
}
