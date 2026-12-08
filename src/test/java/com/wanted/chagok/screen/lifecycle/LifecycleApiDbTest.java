package com.wanted.chagok.screen.lifecycle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.jayway.jsonpath.JsonPath;
import com.wanted.chagok.global.auth.TestJwts;
import com.wanted.chagok.global.auth.TestShopProfile;
import com.wanted.chagok.global.auth.TestTermsAgreement;
import com.wanted.chagok.global.config.ClockConfig;
import java.nio.charset.StandardCharsets;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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
 * API 43~47 고객·차량 비활성화·활성화·삭제를 실제 보안 필터·Controller·Service·MySQL로 본다 (08 8.5, 04 F-CUS-10 K1~K18, X15·X16).
 * 정상·오류·권한·경계 사례와, 43·45가 예약 등록 16과 <b>동시에</b> 부딪힐 때 잠금이 판정과 저장 사이의 틈을 막는지를 본다.
 *
 * <p>동시 요청은 트랜잭션이 따로여야 하므로 롤백을 쓰지 않고, 이 테스트가 만든 행을 {@code @AfterEach}에서 직접 지운다
 * ({@code ReservationConcurrencyDbTest}와 같다). 앱 전체가 뜨므로 MySQL이 필요하다(CI db-test).
 *
 * <p>LIMIT: 두 스레드를 동시에 출발시켜도 어느 쪽이 먼저 잠그는지는 보장하지 못한다. 그래서 어느 쪽이 이겼든 <b>결과가 같은 규칙</b>
 * (한쪽 성공·한쪽 409, 그리고 "유효 예약이 있는 비활성 고객"이나 "예약이 있는데 삭제된 고객"이 생기지 않음)만 단정하고 라운드를 여러 번 돈다.
 */
@Tag("db")
@SpringBootTest
@AutoConfigureMockMvc
class LifecycleApiDbTest {

    private static final int ROUNDS = 6;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Value("${chagok.jwt.secret}")
    private String secret;

    private final String suffix = UUID.randomUUID().toString().substring(0, 8);
    private final LocalDate today = LocalDate.now(ClockConfig.SEOUL);

    private long shopA;
    private long shopB;
    private long owner;
    private long mechanic;
    private long ownerB;
    private int seq;

    @BeforeEach
    void data() {
        shopA = insertAndGetId("INSERT INTO shop (name, phone, created_at) VALUES (?, ?, ?)", "수명주기A" + suffix, "02-000-0001", LocalDateTime.now());
        shopB = insertAndGetId("INSERT INTO shop (name, phone, created_at) VALUES (?, ?, ?)", "수명주기B" + suffix, "02-000-0002", LocalDateTime.now());
        owner = insertStaff(shopA, "lo_" + suffix, "OWNER");
        mechanic = insertStaff(shopA, "lm_" + suffix, "MECHANIC");
        ownerB = insertStaff(shopB, "lb_" + suffix, "OWNER");
        TestTermsAgreement.agreeShop(jdbc, shopA);
        TestShopProfile.complete(jdbc, shopA);
        TestTermsAgreement.agreeShop(jdbc, shopB);
        TestShopProfile.complete(jdbc, shopB);
    }

    @AfterEach
    void cleanUp() {
        for (long shop : new long[] {shopA, shopB}) {
            jdbc.update("DELETE FROM contact_log WHERE shop_id = ?", shop);
            jdbc.update("DELETE FROM reservation_item WHERE shop_id = ?", shop);
            jdbc.update("DELETE FROM reservation WHERE shop_id = ?", shop);
            jdbc.update("DELETE FROM maintenance_record WHERE shop_id = ?", shop);
            jdbc.update("DELETE FROM vehicle WHERE shop_id = ?", shop);
            jdbc.update("DELETE FROM customer_consent_history WHERE shop_id = ?", shop); // customer보다 먼저 (P2-B5 FK)
            jdbc.update("DELETE FROM customer WHERE shop_id = ?", shop);
            jdbc.update("DELETE FROM service_item WHERE shop_id = ?", shop);
            jdbc.update("DELETE FROM terms_agreement WHERE shop_id = ?", shop);
            jdbc.update("DELETE FROM staff WHERE shop_id = ?", shop);
            jdbc.update("DELETE FROM shop WHERE id = ?", shop);
        }
    }

    // ------------------------------------------------------------------ 권한·격리

    @Test
    @DisplayName("K8·X16 정비사는 43~47 모두 403 FORBIDDEN, 서비스 관리자도 403 FORBIDDEN, 데이터는 그대로")
    void onlyOwnerMayCall() throws Exception {
        long customer = newCustomer(shopA);
        long vehicle = newVehicle(shopA, customer);

        for (Outcome o : List.of(
            call(post("/api/customers/" + customer + "/deactivate"), mechanicToken()),
            call(post("/api/customers/" + customer + "/activate"), mechanicToken()),
            call(delete("/api/customers/" + customer), mechanicToken()),
            call(post("/api/vehicles/" + vehicle + "/deactivate"), mechanicToken()),
            call(post("/api/vehicles/" + vehicle + "/activate"), mechanicToken()),
            call(post("/api/customers/" + customer + "/deactivate"), adminToken()),
            call(delete("/api/customers/" + customer), adminToken()),
            call(post("/api/vehicles/" + vehicle + "/deactivate"), adminToken()))) {
            assertThat(o.status()).isEqualTo(403);
            assertThat(o.code()).isEqualTo("FORBIDDEN");
        }
        assertThat(customerStatus(customer)).isEqualTo("ACTIVE");
        assertThat(vehicleActive(vehicle)).isTrue();
    }

    @Test
    @DisplayName("토큰이 없으면 401 AUTH_REQUIRED")
    void noToken() throws Exception {
        long customer = newCustomer(shopA);
        var response = mvc.perform(post("/api/customers/" + customer + "/deactivate")).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(401);
    }

    @Test
    @DisplayName("X15 다른 정비소 고객·차량은 43~47 모두 404 NOT_FOUND이고 B 데이터는 그대로")
    void otherShopIs404() throws Exception {
        long customerB = newCustomer(shopB);
        long vehicleB = newVehicle(shopB, customerB);

        for (Outcome o : List.of(
            call(post("/api/customers/" + customerB + "/deactivate"), ownerToken()),
            call(post("/api/customers/" + customerB + "/activate"), ownerToken()),
            call(delete("/api/customers/" + customerB), ownerToken()),
            call(post("/api/vehicles/" + vehicleB + "/deactivate"), ownerToken()),
            call(post("/api/vehicles/" + vehicleB + "/activate"), ownerToken()),
            call(post("/api/customers/999999999/deactivate"), ownerToken()))) {
            assertThat(o.status()).isEqualTo(404);
            assertThat(o.code()).isEqualTo("NOT_FOUND");
        }
        assertThat(customerStatus(customerB)).isEqualTo("ACTIVE");
        assertThat(vehicleActive(vehicleB)).isTrue();
        assertThat(count("customer", customerB)).isEqualTo(1);
    }

    @Test
    @DisplayName("경로 id가 정수가 아니면 400 INVALID_INPUT")
    void badPathId() throws Exception {
        assertThat(call(post("/api/customers/abc/deactivate"), ownerToken()).status()).isEqualTo(400);
        assertThat(call(post("/api/vehicles/abc/activate"), ownerToken()).status()).isEqualTo(400);
        assertThat(call(delete("/api/customers/abc"), ownerToken()).status()).isEqualTo(400);
    }

    // ------------------------------------------------------------------ 43·44

    @Test
    @DisplayName("43·44 고객 비활성화 → 활성화, 응답 모양, 차량 active는 그대로(K3), 같은 요청을 또 하면 409(K12)")
    void customerRoundTrip() throws Exception {
        long customer = newCustomer(shopA);
        long vehicle = newVehicle(shopA, customer);

        var deactivate = callRaw(post("/api/customers/" + customer + "/deactivate"), ownerToken());
        assertThat(deactivate.status()).isEqualTo(200);
        assertThat(JsonPath.<Integer>read(deactivate.body(), "$.data.customerId")).isEqualTo((int) customer);
        assertThat(JsonPath.<String>read(deactivate.body(), "$.data.status")).isEqualTo("INACTIVE");
        assertThat(customerStatus(customer)).isEqualTo("INACTIVE");
        assertThat(vehicleActive(vehicle)).isTrue();

        Outcome again = call(post("/api/customers/" + customer + "/deactivate"), ownerToken());
        assertThat(again).isEqualTo(new Outcome(409, "INVALID_STATUS_TRANSITION"));

        var activate = callRaw(post("/api/customers/" + customer + "/activate"), ownerToken());
        assertThat(activate.status()).isEqualTo(200);
        assertThat(JsonPath.<String>read(activate.body(), "$.data.status")).isEqualTo("ACTIVE");
        assertThat(call(post("/api/customers/" + customer + "/activate"), ownerToken()))
            .isEqualTo(new Outcome(409, "INVALID_STATUS_TRANSITION"));
    }

    @Test
    @DisplayName("K5 유효 예약이 있으면 43은 409 HAS_ACTIVE_RESERVATION, 지난 날짜의 RESERVED뿐이면 비활성화할 수 있다")
    void activeReservationBlocksDeactivate() throws Exception {
        long customer = newCustomer(shopA);
        long vehicle = newVehicle(shopA, customer);
        long reservation = newReservation(shopA, vehicle, today.plusDays(3).atTime(10, 0), "RESERVED");

        assertThat(call(post("/api/customers/" + customer + "/deactivate"), ownerToken()))
            .isEqualTo(new Outcome(409, "HAS_ACTIVE_RESERVATION"));
        assertThat(customerStatus(customer)).isEqualTo("ACTIVE");

        // 진행 중이면 날짜와 무관하게 유효
        jdbc.update("UPDATE reservation SET status = 'IN_PROGRESS', reserved_at = ? WHERE id = ?", today.minusDays(2).atTime(10, 0), reservation);
        assertThat(call(post("/api/customers/" + customer + "/deactivate"), ownerToken()))
            .isEqualTo(new Outcome(409, "HAS_ACTIVE_RESERVATION"));

        // 지난 날짜의 RESERVED만 있으면 유효 예약이 아니다
        jdbc.update("UPDATE reservation SET status = 'RESERVED' WHERE id = ?", reservation);
        assertThat(call(post("/api/customers/" + customer + "/deactivate"), ownerToken()).status()).isEqualTo(200);
    }

    @Test
    @DisplayName("K5 비활성 차량의 유효 예약도 43을 막는다(차량 active와 무관하게 그 고객의 모든 차량을 본다)")
    void inactiveVehicleReservationStillBlocks() throws Exception {
        long customer = newCustomer(shopA);
        long vehicle = newVehicle(shopA, customer);
        newReservation(shopA, vehicle, today.plusDays(2).atTime(10, 0), "RESERVED");
        jdbc.update("UPDATE vehicle SET active = FALSE WHERE id = ?", vehicle);

        assertThat(call(post("/api/customers/" + customer + "/deactivate"), ownerToken()))
            .isEqualTo(new Outcome(409, "HAS_ACTIVE_RESERVATION"));
    }

    // ------------------------------------------------------------------ 45

    @Test
    @DisplayName("45 이력이 없으면 고객과 차량이 함께 지워지고 data는 null")
    void deleteWithoutHistory() throws Exception {
        long customer = newCustomer(shopA);
        long v1 = newVehicle(shopA, customer);
        long v2 = newVehicle(shopA, customer);

        var response = callRaw(delete("/api/customers/" + customer), ownerToken());
        assertThat(response.status()).isEqualTo(200);
        assertThat(JsonPath.<Object>read(response.body(), "$.data")).isNull();
        assertThat(count("customer", customer)).isZero();
        assertThat(count("vehicle", v1)).isZero();
        assertThat(count("vehicle", v2)).isZero();
    }

    @Test
    @DisplayName("K1·K11 연락 기록·정비 기록·예약(취소 포함) 중 하나라도 있으면 45는 409 HAS_HISTORY이고 아무것도 지워지지 않는다")
    void deleteBlockedByAnyHistory() throws Exception {
        long staff = owner;

        long byContact = newCustomer(shopA);
        long contactVehicle = newVehicle(shopA, byContact);
        jdbc.update("INSERT INTO contact_log (shop_id, customer_id, result, memo, contacted_at, staff_id, created_at) "
            + "VALUES (?, ?, 'ABSENT', NULL, '2020-01-01 10:00:00', ?, NOW())", shopA, byContact, staff);

        long byReservation = newCustomer(shopA);
        long reservationVehicle = newVehicle(shopA, byReservation);
        newReservation(shopA, reservationVehicle, today.minusDays(30).atTime(10, 0), "CANCELED");

        long byRecord = newCustomer(shopA);
        long recordVehicle = newVehicle(shopA, byRecord);
        long item = insertAndGetId("INSERT INTO service_item (shop_id, code, name, cycle_months, cycle_km, active, sort_order, created_at) "
            + "VALUES (?, ?, ?, 6, 10000, TRUE, 1, NOW())", shopA, "I" + suffix, "엔진오일");
        jdbc.update("INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, record_type, source, "
            + "staff_id, created_at, updated_at) VALUES (?, ?, ?, ?, '2026-10-24', 'EXTERNAL', 'CUSTOMER_STATEMENT', ?, NOW(), NOW())",
            shopA, recordVehicle, item, UUID.randomUUID().toString(), staff);

        for (long[] pair : new long[][] {{byContact, contactVehicle}, {byReservation, reservationVehicle}, {byRecord, recordVehicle}}) {
            assertThat(call(delete("/api/customers/" + pair[0]), ownerToken())).isEqualTo(new Outcome(409, "HAS_HISTORY"));
            assertThat(count("customer", pair[0])).isEqualTo(1);
            assertThat(count("vehicle", pair[1])).isEqualTo(1);
        }
    }

    @Test
    @DisplayName("비활성 고객도 이력이 없으면 삭제할 수 있고, 익명화 고객은 45가 409 INVALID_STATUS_TRANSITION(K13)")
    void deleteInactiveAndAnonymized() throws Exception {
        long inactive = newCustomer(shopA);
        jdbc.update("UPDATE customer SET status = 'INACTIVE' WHERE id = ?", inactive);
        assertThat(call(delete("/api/customers/" + inactive), ownerToken()).status()).isEqualTo(200);

        long anonymized = newCustomer(shopA);
        jdbc.update("UPDATE customer SET status = 'ANONYMIZED', anonymized_at = NOW() WHERE id = ?", anonymized);
        assertThat(call(delete("/api/customers/" + anonymized), ownerToken()))
            .isEqualTo(new Outcome(409, "INVALID_STATUS_TRANSITION"));
        assertThat(call(post("/api/customers/" + anonymized + "/deactivate"), ownerToken()))
            .isEqualTo(new Outcome(409, "INVALID_STATUS_TRANSITION"));
        assertThat(call(post("/api/customers/" + anonymized + "/activate"), ownerToken()))
            .isEqualTo(new Outcome(409, "INVALID_STATUS_TRANSITION"));
    }

    // ------------------------------------------------------------------ 46·47

    @Test
    @DisplayName("46·47 차량 비활성화 → 활성화, 응답 모양, 같은 요청을 또 하면 409, 유효 예약이 있으면 46은 409 HAS_ACTIVE_RESERVATION")
    void vehicleRoundTrip() throws Exception {
        long customer = newCustomer(shopA);
        long vehicle = newVehicle(shopA, customer);
        long other = newVehicle(shopA, customer);
        newReservation(shopA, other, today.plusDays(4).atTime(10, 0), "RESERVED");

        assertThat(call(post("/api/vehicles/" + other + "/deactivate"), ownerToken()))
            .isEqualTo(new Outcome(409, "HAS_ACTIVE_RESERVATION"));

        var off = callRaw(post("/api/vehicles/" + vehicle + "/deactivate"), ownerToken());
        assertThat(off.status()).isEqualTo(200);
        assertThat(JsonPath.<Integer>read(off.body(), "$.data.vehicleId")).isEqualTo((int) vehicle);
        assertThat(JsonPath.<Boolean>read(off.body(), "$.data.active")).isFalse();
        assertThat(call(post("/api/vehicles/" + vehicle + "/deactivate"), ownerToken()))
            .isEqualTo(new Outcome(409, "INVALID_STATUS_TRANSITION"));

        var on = callRaw(post("/api/vehicles/" + vehicle + "/activate"), ownerToken());
        assertThat(on.status()).isEqualTo(200);
        assertThat(JsonPath.<Boolean>read(on.body(), "$.data.active")).isTrue();
        assertThat(call(post("/api/vehicles/" + vehicle + "/activate"), ownerToken()))
            .isEqualTo(new Outcome(409, "INVALID_STATUS_TRANSITION"));
    }

    @Test
    @DisplayName("K14 고객이 ACTIVE가 아니면 46·47은 409 INVALID_STATUS_TRANSITION, 고객을 다시 켜면 차량은 자기 값으로 돌아온다(K3)")
    void vehicleFollowsCustomer() throws Exception {
        long customer = newCustomer(shopA);
        long vehicle = newVehicle(shopA, customer);
        long offVehicle = newVehicle(shopA, customer);
        jdbc.update("UPDATE vehicle SET active = FALSE WHERE id = ?", offVehicle);

        assertThat(call(post("/api/customers/" + customer + "/deactivate"), ownerToken()).status()).isEqualTo(200);
        assertThat(call(post("/api/vehicles/" + vehicle + "/deactivate"), ownerToken()))
            .isEqualTo(new Outcome(409, "INVALID_STATUS_TRANSITION"));
        assertThat(call(post("/api/vehicles/" + offVehicle + "/activate"), ownerToken()))
            .isEqualTo(new Outcome(409, "INVALID_STATUS_TRANSITION"));

        assertThat(call(post("/api/customers/" + customer + "/activate"), ownerToken()).status()).isEqualTo(200);
        assertThat(vehicleActive(vehicle)).isTrue();
        assertThat(vehicleActive(offVehicle)).isFalse();
    }

    // ------------------------------------------------------------------ 다른 API의 차단 (16·19·08)

    @Test
    @DisplayName("K16 비활성 고객에는 새 예약(16)·예약 변경(19, 메모만 바꿔도)·차량 추가(08)가 409 INVALID_STATUS_TRANSITION")
    void inactiveCustomerBlocksOtherApis() throws Exception {
        long customer = newCustomer(shopA);
        long vehicle = newVehicle(shopA, customer);
        // 지난 날짜의 RESERVED: 유효 예약이 아니라 43을 막지 않고, 19로 메모만 바꾸는 시도 대상이 된다
        long past = newReservation(shopA, vehicle, today.minusDays(2).atTime(10, 0), "RESERVED");
        assertThat(call(post("/api/customers/" + customer + "/deactivate"), ownerToken()).status()).isEqualTo(200);

        assertThat(call(post("/api/reservations"), ownerToken(),
            "{\"vehicleId\":" + vehicle + ",\"reservedAt\":\"" + today.plusDays(5).atTime(10, 0) + "\",\"assigneeId\":" + owner + "}"))
            .isEqualTo(new Outcome(409, "INVALID_STATUS_TRANSITION"));
        assertThat(call(patch("/api/reservations/" + past), ownerToken(),
            "{\"version\":0,\"purpose\":{\"other\":true,\"memo\":\"메모만\"}}"))
            .isEqualTo(new Outcome(409, "INVALID_STATUS_TRANSITION"));
        assertThat(call(post("/api/customers/" + customer + "/vehicles"), ownerToken(),
            "{\"plateNumber\":\"99가9999\",\"model\":\"K5\"}"))
            .isEqualTo(new Outcome(409, "INVALID_STATUS_TRANSITION"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM reservation WHERE shop_id = ?", Integer.class, shopA)).isEqualTo(1);
    }

    // ------------------------------------------------------------------ 동시 요청 (K9·K10 잠금)

    @Test
    @DisplayName("43과 예약 등록(16)이 동시에: 한쪽만 성공한다 — 유효 예약이 있는 비활성 고객이 생기지 않는다")
    void deactivateVersusCreateReservation() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            long customer = newCustomer(shopA);
            long vehicle = newVehicle(shopA, customer);
            LocalDateTime at = today.plusDays(10).atTime(9, 0).plusMinutes(30L * (seq + round));

            List<Outcome> results = race(
                () -> call(post("/api/customers/" + customer + "/deactivate"), ownerToken()),
                () -> call(post("/api/reservations"), ownerToken(),
                    "{\"vehicleId\":" + vehicle + ",\"reservedAt\":\"" + at + "\",\"assigneeId\":" + owner + "}"));

            Outcome deactivate = results.get(0);
            Outcome create = results.get(1);
            int validReservations = jdbc.queryForObject(
                "SELECT COUNT(*) FROM reservation WHERE vehicle_id = ? AND status = 'RESERVED' AND reserved_at >= ?",
                Integer.class, vehicle, today.atStartOfDay());
            String status = customerStatus(customer);

            if (deactivate.status() == 200) {
                assertThat(create).as("라운드 %d: 비활성화가 먼저 이기면 등록은 409", round)
                    .isEqualTo(new Outcome(409, "INVALID_STATUS_TRANSITION"));
                assertThat(status).isEqualTo("INACTIVE");
                assertThat(validReservations).isZero();
            } else {
                assertThat(deactivate).as("라운드 %d: 등록이 먼저 이기면 비활성화는 409", round)
                    .isEqualTo(new Outcome(409, "HAS_ACTIVE_RESERVATION"));
                assertThat(create.status()).isEqualTo(200);
                assertThat(status).isEqualTo("ACTIVE");
                assertThat(validReservations).isEqualTo(1);
            }
        }
    }

    @Test
    @DisplayName("45와 예약 등록(16)이 동시에: 예약이 달린 채 고객이 지워지거나 500이 나지 않는다")
    void deleteVersusCreateReservation() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            long customer = newCustomer(shopA);
            long vehicle = newVehicle(shopA, customer);
            LocalDateTime at = today.plusDays(12).atTime(9, 0).plusMinutes(30L * (seq + round));

            List<Outcome> results = race(
                () -> call(delete("/api/customers/" + customer), ownerToken()),
                () -> call(post("/api/reservations"), ownerToken(),
                    "{\"vehicleId\":" + vehicle + ",\"reservedAt\":\"" + at + "\",\"assigneeId\":" + owner + "}"));

            Outcome deleted = results.get(0);
            Outcome created = results.get(1);
            int reservations = jdbc.queryForObject("SELECT COUNT(*) FROM reservation WHERE vehicle_id = ?", Integer.class, vehicle);

            if (deleted.status() == 200) {
                assertThat(created.status()).as("라운드 %d: 삭제가 먼저면 등록은 404(차량이 없다)", round).isEqualTo(404);
                assertThat(count("customer", customer)).isZero();
                assertThat(reservations).isZero();
            } else {
                assertThat(deleted).as("라운드 %d: 등록이 먼저면 삭제는 409 HAS_HISTORY", round)
                    .isEqualTo(new Outcome(409, "HAS_HISTORY"));
                assertThat(created.status()).isEqualTo(200);
                assertThat(count("customer", customer)).isEqualTo(1);
                assertThat(reservations).isEqualTo(1);
            }
        }
    }

    @Test
    @DisplayName("43과 예약 변경(19, 일시를 미래로)이 동시에: 한쪽만 성공한다 — 유효 예약이 있는 비활성 고객이 생기지 않는다")
    void deactivateVersusUpdateReservation() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            long customer = newCustomer(shopA);
            long vehicle = newVehicle(shopA, customer);
            // 지난 날짜의 RESERVED: 유효 예약이 아니라 43은 통과하지만, 19로 일시를 미래로 옮기면 유효 예약이 된다
            long past = newReservation(shopA, vehicle, today.minusDays(3).atTime(10, 0), "RESERVED");
            LocalDateTime to = today.plusDays(15).atTime(9, 0).plusMinutes(30L * (seq + round));

            List<Outcome> results = race(
                () -> call(post("/api/customers/" + customer + "/deactivate"), ownerToken()),
                () -> call(patch("/api/reservations/" + past), ownerToken(), "{\"version\":0,\"reservedAt\":\"" + to + "\"}"));

            Outcome deactivate = results.get(0);
            Outcome update = results.get(1);
            int validReservations = jdbc.queryForObject(
                "SELECT COUNT(*) FROM reservation WHERE vehicle_id = ? AND status = 'RESERVED' AND reserved_at >= ?",
                Integer.class, vehicle, today.atStartOfDay());

            if (deactivate.status() == 200) {
                assertThat(update).as("라운드 %d: 비활성화가 먼저 이기면 19는 409", round)
                    .isEqualTo(new Outcome(409, "INVALID_STATUS_TRANSITION"));
                assertThat(customerStatus(customer)).isEqualTo("INACTIVE");
                assertThat(validReservations).isZero();
            } else {
                assertThat(deactivate).as("라운드 %d: 변경이 먼저 이기면 43은 409", round)
                    .isEqualTo(new Outcome(409, "HAS_ACTIVE_RESERVATION"));
                assertThat(update.status()).isEqualTo(200);
                assertThat(customerStatus(customer)).isEqualTo("ACTIVE");
                assertThat(validReservations).isEqualTo(1);
            }
        }
    }

    @Test
    @DisplayName("회귀: 정비사는 같은 prefix의 기존 API(07 상세 조회, 08 차량 추가)를 계속 쓸 수 있다(43~47 규칙이 넓어지지 않았다)")
    void mechanicKeepsExistingCustomerApis() throws Exception {
        long customer = newCustomer(shopA);

        assertThat(call(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/customers/" + customer),
            mechanicToken()).status()).isEqualTo(200);
        assertThat(call(post("/api/customers/" + customer + "/vehicles"), mechanicToken(),
            "{\"plateNumber\":\"88가8888\",\"model\":\"K5\"}").status()).isEqualTo(200);
    }

    // ------------------------------------------------------------------ helpers

    private record Outcome(int status, String code) {
    }

    private record Raw(int status, String body) {
    }

    private String ownerToken() {
        return token(owner, shopA, "OWNER");
    }

    private String mechanicToken() {
        return token(mechanic, shopA, "MECHANIC");
    }

    private String adminToken() {
        return "Bearer " + TestJwts.sign(secret, TestJwts.admin(1, Instant.now().plusSeconds(3600)));
    }

    private String token(long staffId, long shopId, String role) {
        return "Bearer " + TestJwts.sign(secret, TestJwts.staff(staffId, shopId, role, Instant.now().plusSeconds(3600)));
    }

    private Raw callRaw(MockHttpServletRequestBuilder request, String token) throws Exception {
        var response = mvc.perform(request.header("Authorization", token)).andReturn().getResponse();
        return new Raw(response.getStatus(), response.getContentAsString(StandardCharsets.UTF_8));
    }

    private Outcome call(MockHttpServletRequestBuilder request, String token) throws Exception {
        return toOutcome(callRaw(request, token));
    }

    private Outcome call(MockHttpServletRequestBuilder request, String token, String body) throws Exception {
        var response = mvc.perform(request.header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(body))
            .andReturn().getResponse();
        return toOutcome(new Raw(response.getStatus(), response.getContentAsString(StandardCharsets.UTF_8)));
    }

    private static Outcome toOutcome(Raw raw) {
        String code = raw.status() == 200 ? null : JsonPath.<String>read(raw.body(), "$.error.code");
        return new Outcome(raw.status(), code);
    }

    private List<Outcome> race(Callable<Outcome> first, Callable<Outcome> second) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Outcome>> futures = new ArrayList<>();
            for (Callable<Outcome> task : List.of(first, second)) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    return task.call();
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            List<Outcome> results = new ArrayList<>();
            for (Future<Outcome> f : futures) {
                results.add(f.get(30, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private long insertStaff(long shop, String loginId, String role) {
        return insertAndGetId("INSERT INTO staff (shop_id, login_id, password_hash, name, role, created_at) VALUES (?, ?, ?, ?, ?, ?)",
            shop, loginId, "x", loginId, role, LocalDateTime.now());
    }

    private long newCustomer(long shop) {
        return insertAndGetId("INSERT INTO customer (shop_id, name, phone, consent, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?)",
            shop, "고객" + (++seq), "010-0000-" + String.format("%04d", seq), true, LocalDateTime.now(), LocalDateTime.now());
    }

    private long newVehicle(long shop, long customer) {
        return insertAndGetId("INSERT INTO vehicle (shop_id, customer_id, plate_number, created_at, updated_at) VALUES (?, ?, ?, ?, ?)",
            shop, customer, "LC" + suffix + (++seq), LocalDateTime.now(), LocalDateTime.now());
    }

    private long newReservation(long shop, long vehicle, LocalDateTime at, String status) {
        long id = insertAndGetId("INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, assignee_staff_id, created_by_staff_id, "
            + "created_at, updated_at) VALUES (?, ?, ?, 'RESERVED', ?, ?, NOW(), NOW())", shop, vehicle, at, owner, owner);
        if (!"RESERVED".equals(status)) {
            jdbc.update("UPDATE reservation SET status = ? WHERE id = ?", status, id);
        }
        return id;
    }

    private String customerStatus(long customer) {
        return jdbc.queryForObject("SELECT status FROM customer WHERE id = ?", String.class, customer);
    }

    private boolean vehicleActive(long vehicle) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT active FROM vehicle WHERE id = ?", Boolean.class, vehicle));
    }

    private int count(String table, long id) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE id = ?", Integer.class, id);
    }

    /** INSERT와 같은 호출에서 생성 키를 받는다(연결마다 따로인 LAST_INSERT_ID() 대신). */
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
