package com.wanted.chagok.screen.lifecycle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.jayway.jsonpath.JsonPath;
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
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * API 48·49 보관 기간 경과 고객 목록·익명화를 실제 보안 필터·Controller·Service·MySQL로 본다 (08 8.4, 04 F-CUS-11 K6~K9·K20, X15·X16).
 * 정상·오류·권한·격리·경계 사례, 개인정보(응답·로그·DB에 원래 이름·연락처가 남지 않음), 49와 예약 등록(16)이 동시에 부딪힐 때를 본다.
 *
 * <p>익명화는 되돌릴 수 없으므로 <b>테스트 전용 DB</b>에서만 돈다(CI db-test). 이 테스트가 만든 행은 {@code @AfterEach}에서 지운다.
 * 날짜는 {@code ClockConfig.SEOUL}의 오늘 기준 상대값이라 실행하는 날과 상관없다.
 */
@Tag("db")
@SpringBootTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class RetentionApiDbTest {

    private static final String SECRET_NAME = "비밀이름";
    private static final String SECRET_PHONE = "010-7777-8888";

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
    private long itemA;
    private int seq;

    @BeforeEach
    void data() {
        shopA = insertAndGetId("INSERT INTO shop (name, phone, created_at) VALUES (?, ?, ?)", "보관A" + suffix, "02-000-0001", LocalDateTime.now());
        shopB = insertAndGetId("INSERT INTO shop (name, phone, created_at) VALUES (?, ?, ?)", "보관B" + suffix, "02-000-0002", LocalDateTime.now());
        owner = insertStaff(shopA, "ro_" + suffix, "OWNER");
        mechanic = insertStaff(shopA, "rm_" + suffix, "MECHANIC");
        ownerB = insertStaff(shopB, "rb_" + suffix, "OWNER");
        TestTermsAgreement.agreeShop(jdbc, shopA);
        TestShopProfile.complete(jdbc, shopA);
        TestTermsAgreement.agreeShop(jdbc, shopB);
        TestShopProfile.complete(jdbc, shopB);
        itemA = insertAndGetId("INSERT INTO service_item (shop_id, code, name, cycle_months, cycle_km, active, sort_order, created_at) "
            + "VALUES (?, 'OIL', '엔진오일', 6, 10000, TRUE, 1, NOW())", shopA);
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
    @DisplayName("K8·X16 정비사·서비스 관리자는 48·49 모두 403 FORBIDDEN이고 데이터는 그대로, 토큰이 없으면 401")
    void onlyOwnerMayCall() throws Exception {
        long customer = newCustomer(shopA, today.minusYears(7), "ACTIVE");

        for (String token : List.of(mechanicToken(), adminToken())) {
            assertThat(call(get("/api/customers/retention-due"), token)).isEqualTo(new Outcome(403, "FORBIDDEN"));
            assertThat(call(post("/api/customers/" + customer + "/anonymize"), token)).isEqualTo(new Outcome(403, "FORBIDDEN"));
        }
        assertThat(customerStatus(customer)).isEqualTo("ACTIVE");
        assertThat(mvc.perform(get("/api/customers/retention-due")).andReturn().getResponse().getStatus()).isEqualTo(401);
        assertThat(mvc.perform(post("/api/customers/" + customer + "/anonymize")).andReturn().getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    @DisplayName("K9·X15 다른 정비소·없는 고객 49는 404 NOT_FOUND이고 B 데이터는 그대로, 48에 B 고객이 섞이지 않는다")
    void otherShopIs404() throws Exception {
        long customerB = newCustomer(shopB, today.minusYears(7), "ACTIVE");
        long vehicleB = newVehicle(shopB, customerB, "BB" + suffix);
        long customerA = newCustomer(shopA, today.minusYears(7), "ACTIVE");
        long contactB = newContact(shopB, customerB, "CONTACTED", "B 고객 메모");

        assertThat(call(post("/api/customers/" + customerB + "/anonymize"), ownerToken())).isEqualTo(new Outcome(404, "NOT_FOUND"));
        assertThat(call(post("/api/customers/999999999/anonymize"), ownerToken())).isEqualTo(new Outcome(404, "NOT_FOUND"));
        assertThat(customerStatus(customerB)).isEqualTo("ACTIVE");
        assertThat(contactMemo(contactB)).isEqualTo("B 고객 메모"); // 소유 확인(404)이 메모 비우기보다 먼저다
        assertThat(jdbc.queryForObject("SELECT plate_number FROM vehicle WHERE id = ?", String.class, vehicleB)).isEqualTo("BB" + suffix);

        List<Integer> ids = JsonPath.read(callRaw(get("/api/customers/retention-due"), ownerToken()).body(), "$.data.items[*].customerId");
        assertThat(ids).containsExactly((int) customerA);
    }

    @Test
    @DisplayName("49 경로 id가 정수가 아니면 400, 48 쪽 나누기 값이 잘못되면 400 INVALID_INPUT")
    void badInput() throws Exception {
        assertThat(call(post("/api/customers/abc/anonymize"), ownerToken()).status()).isEqualTo(400);
        assertThat(call(get("/api/customers/retention-due?page=-1"), ownerToken())).isEqualTo(new Outcome(400, "INVALID_INPUT"));
        assertThat(call(get("/api/customers/retention-due?size=0"), ownerToken())).isEqualTo(new Outcome(400, "INVALID_INPUT"));
    }

    // ------------------------------------------------------------------ 48

    @Test
    @DisplayName("48 경계: 기준일+5년=오늘은 나오고 하루 모자라면 안 나온다, 방문 없으면 등록일 기준")
    void listBoundary() throws Exception {
        long exact = newCustomer(shopA, today.minusYears(5), "ACTIVE");
        newCustomer(shopA, firstNotReachedBaseDate(), "ACTIVE");
        long older = newCustomer(shopA, today.minusYears(8), "ACTIVE");

        var body = callRaw(get("/api/customers/retention-due"), ownerToken()).body();

        // 기준일 오름차순: 8년 전 등록이 먼저
        assertThat(JsonPath.<List<Integer>>read(body, "$.data.items[*].customerId")).containsExactly((int) older, (int) exact);
        assertThat(JsonPath.<String>read(body, "$.data.items[0].baseDate")).isEqualTo(today.minusYears(8).toString());
        assertThat(JsonPath.<Object>read(body, "$.data.items[0].lastVisitDate")).isNull();
        assertThat(JsonPath.<Integer>read(body, "$.data.totalElements")).isEqualTo(2);
    }

    @Test
    @DisplayName("48 기준일: 마지막 방문일이 기준(차량 여러 대는 가장 늦은 방문), 외부 기록만 있는 방문은 기준에서 제외")
    void listBaseDate() throws Exception {
        // 등록은 오래됐지만 최근 방문이 있으면 안 나온다
        long recent = newCustomer(shopA, today.minusYears(9), "ACTIVE");
        long recentVehicle = newVehicle(shopA, recent, "RC" + suffix);
        newRecord(recentVehicle, today.minusDays(30), "REPLACE", "SHOP");

        // 차량 2대: 오래된 방문 + 5년 전 정확히 → 가장 늦은 방문이 기준
        long two = newCustomer(shopA, today.minusYears(9), "ACTIVE");
        long v1 = newVehicle(shopA, two, "T1" + suffix);
        long v2 = newVehicle(shopA, two, "T2" + suffix);
        newRecord(v1, today.minusYears(7), "REPLACE", "SHOP");
        newRecord(v2, today.minusYears(5), "INSPECT", "SHOP");

        // 최근 외부 기록만 있으면 방문이 아니라 등록일(6년 전)이 기준
        long externalOnly = newCustomer(shopA, today.minusYears(6), "ACTIVE");
        long ev = newVehicle(shopA, externalOnly, "EX" + suffix);
        newRecord(ev, today.minusDays(3), "EXTERNAL", "CUSTOMER_STATEMENT");

        var body = callRaw(get("/api/customers/retention-due"), ownerToken()).body();

        // 기준일 오름차순: 외부 기록만 있는 고객(등록일 6년 전)이 먼저, 그다음 차량 2대 고객(마지막 방문 5년 전)
        assertThat(JsonPath.<List<Integer>>read(body, "$.data.items[*].customerId")).containsExactly((int) externalOnly, (int) two);
        assertThat(JsonPath.<Object>read(body, "$.data.items[0].lastVisitDate")).isNull();
        assertThat(JsonPath.<String>read(body, "$.data.items[0].baseDate")).isEqualTo(today.minusYears(6).toString());
        assertThat(JsonPath.<String>read(body, "$.data.items[1].lastVisitDate")).isEqualTo(today.minusYears(5).toString());
        assertThat(JsonPath.<String>read(body, "$.data.items[1].baseDate")).isEqualTo(today.minusYears(5).toString());
        assertThat(JsonPath.<List<String>>read(body, "$.data.items[1].vehicles[*].plateNumber"))
            .containsExactly("T1" + suffix, "T2" + suffix);
    }

    @Test
    @DisplayName("K20 48: 비활성 고객은 나오고 익명화할 수 있고, 익명화한 고객은 나오지 않으며 다시 49는 409 INVALID_STATUS_TRANSITION")
    void inactiveListedAnonymizedNot() throws Exception {
        long inactive = newCustomer(shopA, today.minusYears(7), "INACTIVE");
        long anonymized = newCustomer(shopA, today.minusYears(7), "ACTIVE");

        assertThat(callRaw(post("/api/customers/" + anonymized + "/anonymize"), ownerToken()).status()).isEqualTo(200);

        var body = callRaw(get("/api/customers/retention-due"), ownerToken()).body();
        assertThat(JsonPath.<List<Integer>>read(body, "$.data.items[*].customerId")).containsExactly((int) inactive);

        assertThat(call(post("/api/customers/" + anonymized + "/anonymize"), ownerToken()))
            .isEqualTo(new Outcome(409, "INVALID_STATUS_TRANSITION"));
        assertThat(callRaw(post("/api/customers/" + inactive + "/anonymize"), ownerToken()).status()).isEqualTo(200);
        assertThat(customerStatus(inactive)).isEqualTo("ANONYMIZED");
    }

    @Test
    @DisplayName("48 쪽 나누기: 쪽 크기대로 자르고 totalElements·totalPages는 전체 기준")
    void listPaging() throws Exception {
        for (int i = 0; i < 3; i++) {
            newCustomer(shopA, today.minusYears(6).minusDays(i), "ACTIVE");
        }

        var body = callRaw(get("/api/customers/retention-due?page=1&size=2"), ownerToken()).body();

        assertThat(JsonPath.<List<Object>>read(body, "$.data.items")).hasSize(1);
        assertThat(JsonPath.<Integer>read(body, "$.data.page")).isEqualTo(1);
        assertThat(JsonPath.<Integer>read(body, "$.data.size")).isEqualTo(2);
        assertThat(JsonPath.<Integer>read(body, "$.data.totalElements")).isEqualTo(3);
        assertThat(JsonPath.<Integer>read(body, "$.data.totalPages")).isEqualTo(2);
    }

    // ------------------------------------------------------------------ 49

    @Test
    @DisplayName("K6 5년 미경과 → 409 RETENTION_NOT_REACHED, 이름·연락처·차량 번호는 그대로 (예약 확인보다 먼저)")
    void notReached() throws Exception {
        long customer = newCustomer(shopA, firstNotReachedBaseDate(), "ACTIVE");
        long vehicle = newVehicle(shopA, customer, "NR" + suffix);
        newReservation(vehicle, today.plusDays(3).atTime(10, 0), "RESERVED");

        assertThat(call(post("/api/customers/" + customer + "/anonymize"), ownerToken()))
            .isEqualTo(new Outcome(409, "RETENTION_NOT_REACHED"));
        assertCustomerIntact(customer);
        assertThat(plate(vehicle)).isEqualTo("NR" + suffix);
    }

    @Test
    @DisplayName("49 유효 예약이 있으면 409 HAS_ACTIVE_RESERVATION이고 그대로, 지난 날짜의 RESERVED뿐이면 익명화할 수 있다")
    void activeReservationBlocks() throws Exception {
        long customer = newCustomer(shopA, today.minusYears(7), "ACTIVE");
        long vehicle = newVehicle(shopA, customer, "AR" + suffix);
        long active = newReservation(vehicle, today.plusDays(3).atTime(10, 0), "RESERVED");
        long contact = newContact(shopA, customer, "CONTACTED", "예약 중이라 남아야 하는 메모");

        assertThat(call(post("/api/customers/" + customer + "/anonymize"), ownerToken()))
            .isEqualTo(new Outcome(409, "HAS_ACTIVE_RESERVATION"));
        assertCustomerIntact(customer);
        assertThat(contactMemo(contact)).isEqualTo("예약 중이라 남아야 하는 메모");
        assertThat(plate(vehicle)).isEqualTo("AR" + suffix);

        jdbc.update("UPDATE reservation SET reserved_at = ? WHERE id = ?", today.minusDays(3).atTime(10, 0), active);
        assertThat(callRaw(post("/api/customers/" + customer + "/anonymize"), ownerToken()).status()).isEqualTo(200);
    }

    @Test
    @DisplayName("K7 5년 경과 → 이름·연락처 파기, 동의 해제, 차량 번호 익명-{id}, 차량 정보·정비 이력·예약은 유지, 응답 시각은 DB 값과 같다")
    void anonymizeKeepsHistory(CapturedOutput output) throws Exception {
        long customer = newCustomer(shopA, today.minusYears(7), "ACTIVE");
        long v1 = newVehicle(shopA, customer, "K1" + suffix);
        long v2 = newVehicle(shopA, customer, "K2" + suffix);
        jdbc.update("UPDATE vehicle SET model = 'K3', model_year = 2020, latest_mileage = 45000 WHERE id = ?", v1);
        newRecord(v1, today.minusYears(7), "REPLACE", "SHOP");
        long reservation = newReservation(v2, today.minusYears(6).atTime(10, 0), "COMPLETED");
        long contactBefore = jdbc.queryForObject("SELECT COUNT(*) FROM maintenance_record WHERE shop_id = ?", Long.class, shopA);

        var raw = callRaw(post("/api/customers/" + customer + "/anonymize"), ownerToken());

        assertThat(raw.status()).isEqualTo(200);
        assertThat(JsonPath.<Integer>read(raw.body(), "$.data.customerId")).isEqualTo((int) customer);
        assertThat(raw.body()).doesNotContain(SECRET_NAME).doesNotContain(SECRET_PHONE);

        var row = jdbc.queryForMap("SELECT name, phone, consent, status, anonymized_at FROM customer WHERE id = ?", customer);
        assertThat(row.get("name")).isEqualTo("(삭제된 고객)");
        assertThat(row.get("phone")).isEqualTo("");
        assertThat((Boolean) row.get("consent")).isFalse();
        assertThat(row.get("status")).isEqualTo("ANONYMIZED");
        assertThat((LocalDateTime) row.get("anonymized_at"))
            .isEqualTo(LocalDateTime.parse(JsonPath.<String>read(raw.body(), "$.data.anonymizedAt")));

        assertThat(plate(v1)).isEqualTo("익명-" + v1);
        assertThat(plate(v2)).isEqualTo("익명-" + v2);
        var vehicle = jdbc.queryForMap("SELECT model, model_year, latest_mileage FROM vehicle WHERE id = ?", v1);
        assertThat(vehicle.get("model")).isEqualTo("K3");
        assertThat(((Number) vehicle.get("model_year")).intValue()).isEqualTo(2020);
        assertThat(((Number) vehicle.get("latest_mileage")).intValue()).isEqualTo(45000);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM maintenance_record WHERE shop_id = ?", Long.class, shopA)).isEqualTo(contactBefore);
        assertThat(jdbc.queryForObject("SELECT status FROM reservation WHERE id = ?", String.class, reservation)).isEqualTo("COMPLETED");

        // 개인정보: 요청 처리 중 로그에도 원래 이름·연락처가 남지 않는다
        assertThat(output.getAll()).doesNotContain(SECRET_NAME).doesNotContain(SECRET_PHONE);
    }

    @Test
    @DisplayName("49 연락 기록 memo만 비우고 결과·연락일·기록 계정은 유지, 다른 고객·다른 정비소 기록과 정비·예약 메모는 그대로")
    void anonymizeClearsOnlyContactMemos() throws Exception {
        long customer = newCustomer(shopA, today.minusYears(7), "ACTIVE");
        long vehicle = newVehicle(shopA, customer, "MM" + suffix);
        long other = newCustomer(shopA, today.minusYears(1), "ACTIVE");
        long customerB = newCustomer(shopB, today.minusYears(7), "ACTIVE");
        long mine1 = newContact(shopA, customer, "ABSENT", "메모1 " + SECRET_NAME);
        long mine2 = newContact(shopA, customer, "CONTACTED", "메모2");
        long noMemo = newContact(shopA, customer, "CONTACTED", null);
        long others = newContact(shopA, other, "CONTACTED", "다른 고객 메모");
        long inB = newContact(shopB, customerB, "CONTACTED", "B 메모");
        newRecordWithMemo(vehicle, today.minusYears(7), "정비 메모 보존");
        long reservation = newReservation(vehicle, today.minusYears(6).atTime(10, 0), "COMPLETED");
        jdbc.update("UPDATE reservation SET purpose_memo = ? WHERE id = ?", "예약 메모 보존", reservation);
        var before = jdbc.queryForMap("SELECT result, contacted_at, staff_id FROM contact_log WHERE id = ?", mine1);

        assertThat(callRaw(post("/api/customers/" + customer + "/anonymize"), ownerToken()).status()).isEqualTo(200);

        assertThat(contactMemo(mine1)).isNull();
        assertThat(contactMemo(mine2)).isNull();
        assertThat(contactMemo(noMemo)).isNull();
        assertThat(jdbc.queryForMap("SELECT result, contacted_at, staff_id FROM contact_log WHERE id = ?", mine1)).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT result FROM contact_log WHERE id = ?", String.class, mine2)).isEqualTo("CONTACTED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM contact_log WHERE customer_id = ?", Integer.class, customer)).isEqualTo(3);
        assertThat(contactMemo(others)).isEqualTo("다른 고객 메모");
        assertThat(contactMemo(inB)).isEqualTo("B 메모");
        assertThat(jdbc.queryForObject("SELECT memo FROM maintenance_record WHERE vehicle_id = ?", String.class, vehicle)).isEqualTo("정비 메모 보존");
        assertThat(jdbc.queryForObject("SELECT purpose_memo FROM reservation WHERE id = ?", String.class, reservation)).isEqualTo("예약 메모 보존");
    }

    @Test
    @DisplayName("49가 거절되면(5년 미경과) 연락 기록 memo는 그대로다")
    void rejectedAnonymizeKeepsContactMemos() throws Exception {
        long customer = newCustomer(shopA, today.minusYears(1), "ACTIVE");
        long contact = newContact(shopA, customer, "CONTACTED", "남아야 하는 메모");

        assertThat(call(post("/api/customers/" + customer + "/anonymize"), ownerToken()))
            .isEqualTo(new Outcome(409, "RETENTION_NOT_REACHED"));

        assertThat(contactMemo(contact)).isEqualTo("남아야 하는 메모");
    }

    @Test
    @DisplayName("오류 응답에도 이름·연락처가 실리지 않는다 (409)")
    void errorBodyHasNoPersonalData() throws Exception {
        long customer = newCustomer(shopA, today.minusYears(1), "ACTIVE");

        var raw = callRaw(post("/api/customers/" + customer + "/anonymize"), ownerToken());

        assertThat(raw.status()).isEqualTo(409);
        assertThat(raw.body()).doesNotContain(SECRET_NAME).doesNotContain(SECRET_PHONE);
    }

    @Test
    @DisplayName("익명화한 고객은 05 검색에서 includeInactive=true여도 나오지 않는다 (K13)")
    void anonymizedNotInSearch() throws Exception {
        long customer = newCustomer(shopA, today.minusYears(7), "ACTIVE");
        callRaw(post("/api/customers/" + customer + "/anonymize"), ownerToken());

        var body = callRaw(get("/api/customers?includeInactive=true"), ownerToken()).body();

        assertThat(JsonPath.<List<Integer>>read(body, "$.data.items[*].customerId")).doesNotContain((int) customer);
    }

    @Test
    @DisplayName("익명화한 고객의 상세 07은 그대로 조회된다: 이름 (삭제된 고객), 빈 연락처, ANONYMIZED, 차량 번호 익명-{id}")
    void anonymizedDetailStillReadable() throws Exception {
        long customer = newCustomer(shopA, today.minusYears(7), "ACTIVE");
        long vehicle = newVehicle(shopA, customer, "DT" + suffix);
        callRaw(post("/api/customers/" + customer + "/anonymize"), ownerToken());

        var raw = callRaw(get("/api/customers/" + customer), ownerToken());

        assertThat(raw.status()).isEqualTo(200);
        assertThat(JsonPath.<String>read(raw.body(), "$.data.name")).isEqualTo("(삭제된 고객)");
        assertThat(JsonPath.<String>read(raw.body(), "$.data.phone")).isEmpty();
        assertThat(JsonPath.<Boolean>read(raw.body(), "$.data.consent")).isFalse();
        assertThat(JsonPath.<String>read(raw.body(), "$.data.status")).isEqualTo("ANONYMIZED");
        assertThat(JsonPath.<String>read(raw.body(), "$.data.vehicles[0].plateNumber")).isEqualTo("익명-" + vehicle);
    }

    // ------------------------------------------------------------------ 동시 요청 (잠금)

    @Test
    @DisplayName("49와 예약 등록(16)이 동시에: 한쪽만 성공한다 — 유효 예약이 있는 익명화 고객이 생기지 않는다")
    void anonymizeVersusCreateReservation() throws Exception {
        for (int round = 0; round < 6; round++) {
            long customer = newCustomer(shopA, today.minusYears(7), "ACTIVE");
            long vehicle = newVehicle(shopA, customer, "CR" + suffix + round);
            LocalDateTime at = today.plusDays(10).atTime(9, 0).plusMinutes(30L * (seq + round));

            List<Outcome> results = race(
                () -> call(post("/api/customers/" + customer + "/anonymize"), ownerToken()),
                () -> call(post("/api/reservations"), ownerToken(),
                    "{\"vehicleId\":" + vehicle + ",\"reservedAt\":\"" + at + "\",\"assigneeId\":" + owner + "}"));

            Outcome anonymize = results.get(0);
            Outcome create = results.get(1);
            int validReservations = jdbc.queryForObject(
                "SELECT COUNT(*) FROM reservation WHERE vehicle_id = ? AND status = 'RESERVED' AND reserved_at >= ?",
                Integer.class, vehicle, today.atStartOfDay());

            if (anonymize.status() == 200) {
                assertThat(create).as("라운드 %d: 익명화가 먼저 이기면 등록은 409", round)
                    .isEqualTo(new Outcome(409, "INVALID_STATUS_TRANSITION"));
                assertThat(customerStatus(customer)).isEqualTo("ANONYMIZED");
                assertThat(validReservations).isZero();
            } else {
                assertThat(anonymize).as("라운드 %d: 등록이 먼저 이기면 익명화는 409", round)
                    .isEqualTo(new Outcome(409, "HAS_ACTIVE_RESERVATION"));
                assertThat(create.status()).isEqualTo(200);
                assertThat(customerStatus(customer)).isEqualTo("ACTIVE");
                assertThat(validReservations).isEqualTo(1);
            }
        }
    }

    @Test
    @DisplayName("49와 방문 기록 저장(12)이 동시에: 한쪽만 성공한다 — 익명화된 고객에게 방문 기록이 생기지 않는다")
    void anonymizeVersusSaveVisit() throws Exception {
        for (int round = 0; round < 6; round++) {
            long customer = newCustomer(shopA, today.minusYears(7), "ACTIVE");
            long vehicle = newVehicle(shopA, customer, "VS" + suffix + round);

            List<Outcome> results = race(
                () -> call(post("/api/customers/" + customer + "/anonymize"), ownerToken()),
                () -> call(post("/api/vehicles/" + vehicle + "/visits"), ownerToken(),
                    "{\"visitDate\":\"" + today + "\",\"mileage\":1000,\"vehicle\":{\"modelYear\":2020},"
                        + "\"records\":[{\"itemId\":" + itemA + ",\"type\":\"REPLACE\"}]}"));

            Outcome anonymize = results.get(0);
            Outcome visit = results.get(1);
            int records = jdbc.queryForObject("SELECT COUNT(*) FROM maintenance_record WHERE vehicle_id = ?", Integer.class, vehicle);

            if (anonymize.status() == 200) {
                assertThat(visit).as("라운드 %d: 익명화가 먼저 이기면 방문 기록은 409", round)
                    .isEqualTo(new Outcome(409, "INVALID_STATUS_TRANSITION"));
                assertThat(customerStatus(customer)).isEqualTo("ANONYMIZED");
                assertThat(records).isZero();
            } else {
                assertThat(anonymize).as("라운드 %d: 방문 기록이 먼저 이기면 방문일이 오늘이라 익명화는 409", round)
                    .isEqualTo(new Outcome(409, "RETENTION_NOT_REACHED"));
                assertThat(visit.status()).isEqualTo(200);
                assertThat(customerStatus(customer)).isEqualTo("ACTIVE");
                assertThat(records).isEqualTo(1);
            }
        }
    }

    @Test
    @DisplayName("49와 연락 결과 기록(29)이 동시에: 익명화된 고객에게 메모가 남지 않는다")
    void anonymizeVersusRecordContact() throws Exception {
        for (int round = 0; round < 6; round++) {
            long customer = newCustomer(shopA, today.minusYears(7), "ACTIVE");
            newVehicle(shopA, customer, "CT" + suffix + round);

            List<Outcome> results = race(
                () -> call(post("/api/customers/" + customer + "/anonymize"), ownerToken()),
                () -> call(post("/api/contacts"), ownerToken(),
                    "{\"customerId\":" + customer + ",\"result\":\"CONTACTED\",\"memo\":\"" + SECRET_NAME + "\"}"));

            Outcome anonymize = results.get(0);
            Outcome contact = results.get(1);
            int memos = jdbc.queryForObject(
                "SELECT COUNT(*) FROM contact_log WHERE customer_id = ? AND memo IS NOT NULL", Integer.class, customer);

            // 연락 기록이 먼저면 200(그 뒤 49가 메모를 비움), 익명화가 먼저면 409. 어느 쪽이든 익명화는 성공하고 메모는 남지 않는다
            assertThat(anonymize.status()).as("라운드 %d: 익명화", round).isEqualTo(200);
            assertThat(contact.status() == 200 || contact.equals(new Outcome(409, "INVALID_STATUS_TRANSITION")))
                .as("라운드 %d: 연락 기록 %s", round, contact).isTrue();
            assertThat(customerStatus(customer)).isEqualTo("ANONYMIZED");
            assertThat(memos).as("라운드 %d: 익명화된 고객의 메모", round).isZero();
        }
    }

    @Test
    @DisplayName("연락 결과 기록(29)은 다른 트랜잭션이 고객 행을 잡고 있으면 기다리고, 익명화가 커밋되면 409다")
    void recordContactWaitsForCustomerRowLock() throws Exception {
        long customer = newCustomer(shopA, today.minusYears(7), "ACTIVE");
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Outcome> contact;
            // 실행기는 바깥 try 하나로 감싼다: 잠금 회귀로 아래 단언이 먼저 실패해도 finally가 워커 스레드를 정리한다
            try (Connection holder = jdbc.getDataSource().getConnection()) {
                holder.setAutoCommit(false);
                try (Statement st = holder.createStatement()) {
                    st.executeQuery("SELECT id FROM customer WHERE id = " + customer + " FOR UPDATE").close();

                    contact = pool.submit(() -> call(post("/api/contacts"), ownerToken(),
                        "{\"customerId\":" + customer + ",\"result\":\"CONTACTED\",\"memo\":\"" + SECRET_NAME + "\"}"));

                    // 고객 행이 잠겨 있는 동안 29는 끝나지 못한다(잠금 없이 읽었다면 곧바로 200으로 끝났을 것이다)
                    assertThatThrownBy(() -> contact.get(1500, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);

                    st.executeUpdate("UPDATE customer SET status = 'ANONYMIZED', anonymized_at = NOW() WHERE id = " + customer);
                    holder.commit();
                }
                holder.setAutoCommit(true);
            }
            // 잠금이 풀린 뒤 29는 커밋된 익명화 상태를 보고 409다
            assertThat(contact.get(30, TimeUnit.SECONDS)).isEqualTo(new Outcome(409, "INVALID_STATUS_TRANSITION"));
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM contact_log WHERE customer_id = ?", Integer.class, customer)).isZero();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("익명화한 고객·차량은 22·23 수정으로 되살아나지 않는다: 409 INVALID_STATUS_TRANSITION이고 이름·연락처·차량 번호가 그대로")
    void anonymizedCustomerCannotBeEditedBack() throws Exception {
        long customer = newCustomer(shopA, today.minusYears(7), "ACTIVE");
        long vehicle = newVehicle(shopA, customer, "ED" + suffix);
        assertThat(call(post("/api/customers/" + customer + "/anonymize"), ownerToken()).status()).isEqualTo(200);
        int customerVersion = jdbc.queryForObject("SELECT version FROM customer WHERE id = ?", Integer.class, customer);
        int vehicleVersion = jdbc.queryForObject("SELECT version FROM vehicle WHERE id = ?", Integer.class, vehicle);

        // 정비사 토큰으로도 막힌다(22·23은 정비사에게 열려 있다)
        assertThat(call(patch("/api/customers/" + customer), mechanicToken(),
            "{\"version\":" + customerVersion + ",\"name\":\"" + SECRET_NAME + "\",\"phone\":\"" + SECRET_PHONE + "\",\"consent\":true}"))
            .isEqualTo(new Outcome(409, "INVALID_STATUS_TRANSITION"));
        assertThat(call(patch("/api/vehicles/" + vehicle), mechanicToken(),
            "{\"version\":" + vehicleVersion + ",\"plateNumber\":\"REAL" + suffix + "\"}"))
            .isEqualTo(new Outcome(409, "INVALID_STATUS_TRANSITION"));

        var row = jdbc.queryForMap("SELECT name, phone, consent, status FROM customer WHERE id = ?", customer);
        assertThat(row.get("name")).isEqualTo("(삭제된 고객)");
        assertThat(row.get("phone")).isEqualTo("");
        assertThat((Boolean) row.get("consent")).isFalse();
        assertThat(row.get("status")).isEqualTo("ANONYMIZED");
        assertThat(plate(vehicle)).isEqualTo("익명-" + vehicle);
    }

    @Test
    @DisplayName("22·23 확인 순서: 익명화 409가 version·연식 검사보다 먼저이고, 다른 정비소의 익명화 고객은 404다")
    void editOrderForAnonymizedCustomer() throws Exception {
        long customer = newCustomer(shopA, today.minusYears(7), "ACTIVE");
        long vehicle = newVehicle(shopA, customer, "OR" + suffix);
        assertThat(call(post("/api/customers/" + customer + "/anonymize"), ownerToken()).status()).isEqualTo(200);
        int customerVersion = jdbc.queryForObject("SELECT version FROM customer WHERE id = ?", Integer.class, customer);
        int vehicleVersion = jdbc.queryForObject("SELECT version FROM vehicle WHERE id = ?", Integer.class, vehicle);

        // version이 낡아도 409 CONCURRENT_MODIFICATION이 아니라 익명화 409다
        assertThat(call(patch("/api/customers/" + customer), ownerToken(), "{\"version\":" + (customerVersion + 5) + ",\"name\":\"x\"}"))
            .isEqualTo(new Outcome(409, "INVALID_STATUS_TRANSITION"));
        // 연식이 상한을 넘고 version도 낡아도 400·409 CONCURRENT_MODIFICATION이 아니라 익명화 409다
        assertThat(call(patch("/api/vehicles/" + vehicle), ownerToken(),
            "{\"version\":" + (vehicleVersion + 5) + ",\"modelYear\":" + (today.getYear() + 5) + "}"))
            .isEqualTo(new Outcome(409, "INVALID_STATUS_TRANSITION"));

        // 다른 정비소의 익명화 고객은 404다 (소유 확인이 익명화 확인보다 먼저라 남의 상태가 드러나지 않는다)
        long customerB = newCustomer(shopB, today.minusYears(7), "ACTIVE");
        long vehicleB = newVehicle(shopB, customerB, "OB" + suffix);
        jdbc.update("UPDATE customer SET status = 'ANONYMIZED', anonymized_at = NOW() WHERE id = ?", customerB);
        assertThat(call(patch("/api/customers/" + customerB), ownerToken(), "{\"version\":0,\"name\":\"x\"}"))
            .isEqualTo(new Outcome(404, "NOT_FOUND"));
        assertThat(call(patch("/api/vehicles/" + vehicleB), ownerToken(), "{\"version\":0,\"plateNumber\":\"ZZ" + suffix + "\"}"))
            .isEqualTo(new Outcome(404, "NOT_FOUND"));
    }

    @Test
    @DisplayName("비활성 고객·차량은 22·23으로 계속 수정할 수 있다 (막는 것은 익명화뿐)")
    void inactiveCustomerCanStillBeEdited() throws Exception {
        long customer = newCustomer(shopA, today.minusYears(1), "INACTIVE");
        long vehicle = newVehicle(shopA, customer, "IN" + suffix);
        int customerVersion = jdbc.queryForObject("SELECT version FROM customer WHERE id = ?", Integer.class, customer);
        int vehicleVersion = jdbc.queryForObject("SELECT version FROM vehicle WHERE id = ?", Integer.class, vehicle);

        assertThat(call(patch("/api/customers/" + customer), ownerToken(), "{\"version\":" + customerVersion + ",\"name\":\"바뀐이름\"}").status())
            .isEqualTo(200);
        assertThat(call(patch("/api/vehicles/" + vehicle), ownerToken(), "{\"version\":" + vehicleVersion + ",\"plateNumber\":\"NEW" + suffix + "\"}").status())
            .isEqualTo(200);
    }

    @Test
    @DisplayName("22·23은 다른 트랜잭션이 고객 행을 잡고 있으면 기다리고, 익명화가 커밋되면 409다 (차량 번호가 이미 `익명-{id}` 꼴이어도 되돌리지 못한다)")
    void editWaitsForCustomerRowLock() throws Exception {
        long customer = newCustomer(shopA, today.minusYears(7), "ACTIVE");
        long vehicle = newVehicle(shopA, customer, "익명-" + suffix); // 49가 차량 행을 바꾸지 않는 드문 경우(번호가 이미 같은 꼴)를 흉내 낸다
        int customerVersion = jdbc.queryForObject("SELECT version FROM customer WHERE id = ?", Integer.class, customer);
        int vehicleVersion = jdbc.queryForObject("SELECT version FROM vehicle WHERE id = ?", Integer.class, vehicle);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Outcome> editCustomer;
            Future<Outcome> editVehicle;
            // 실행기는 바깥 try 하나로 감싼다: 잠금 회귀로 아래 단언이 먼저 실패해도 finally가 워커 스레드를 정리한다
            try (Connection holder = jdbc.getDataSource().getConnection()) {
                holder.setAutoCommit(false);
                try (Statement st = holder.createStatement()) {
                    st.executeQuery("SELECT id FROM customer WHERE id = " + customer + " FOR UPDATE").close();

                    editCustomer = pool.submit(() -> call(patch("/api/customers/" + customer), ownerToken(),
                        "{\"version\":" + customerVersion + ",\"name\":\"" + SECRET_NAME + "\"}"));
                    editVehicle = pool.submit(() -> call(patch("/api/vehicles/" + vehicle), ownerToken(),
                        "{\"version\":" + vehicleVersion + ",\"plateNumber\":\"REAL" + suffix + "\"}"));

                    // 고객 행이 잠겨 있는 동안 둘 다 끝나지 못한다(잠금 없이 읽었다면 곧바로 200으로 끝났을 것이다)
                    assertThatThrownBy(() -> editCustomer.get(1500, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
                    assertThatThrownBy(() -> editVehicle.get(100, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);

                    st.executeUpdate("UPDATE customer SET name = '(삭제된 고객)', phone = '', consent = FALSE, status = 'ANONYMIZED', "
                        + "anonymized_at = NOW() WHERE id = " + customer);
                    holder.commit();
                }
                holder.setAutoCommit(true);
            }
            assertThat(editCustomer.get(30, TimeUnit.SECONDS)).isEqualTo(new Outcome(409, "INVALID_STATUS_TRANSITION"));
            assertThat(editVehicle.get(30, TimeUnit.SECONDS)).isEqualTo(new Outcome(409, "INVALID_STATUS_TRANSITION"));
            assertThat(plate(vehicle)).isEqualTo("익명-" + suffix);
            assertThat(jdbc.queryForObject("SELECT name FROM customer WHERE id = ?", String.class, customer)).isEqualTo("(삭제된 고객)");
        } finally {
            pool.shutdownNow();
        }
    }

    // ------------------------------------------------------------------ helpers

    private record Outcome(int status, String code) {
    }

    /**
     * 5년이 아직 지나지 않은 기준일 중 가장 이른 날. 단순히 {@code today.minusYears(5).plusDays(1)}로 잡으면 오늘이 윤년의 2/28일 때 그 날이
     * 2/29가 되고, 서비스의 {@code plusYears(5)}가 평년 2/28(=오늘)로 맞춰 「경과」로 판정한다(CodeRabbit #128). 그래서 만료일이 오늘보다 늦어질
     * 때까지 하루씩 민다.
     */
    private LocalDate firstNotReachedBaseDate() {
        LocalDate base = today.minusYears(5).plusDays(1);
        while (!base.plusYears(5).isAfter(today)) {
            base = base.plusDays(1);
        }
        return base;
    }

    private record Raw(int status, String body) {
    }

    private void assertCustomerIntact(long customer) {
        var row = jdbc.queryForMap("SELECT name, phone, consent, status, anonymized_at FROM customer WHERE id = ?", customer);
        assertThat(row.get("name")).isEqualTo(SECRET_NAME);
        assertThat(row.get("phone")).isEqualTo(SECRET_PHONE);
        assertThat((Boolean) row.get("consent")).isTrue();
        assertThat(row.get("anonymized_at")).isNull();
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

    /** 이름·연락처는 항상 같은 가상 값이라 응답·로그에 남지 않는지 한 번에 확인할 수 있다 (POL-40). */
    private long newCustomer(long shop, LocalDate registered, String status) {
        LocalDateTime created = registered.atTime(9, 0);
        long id = insertAndGetId("INSERT INTO customer (shop_id, name, phone, consent, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?)",
            shop, SECRET_NAME, SECRET_PHONE, true, created, created);
        if (!"ACTIVE".equals(status)) {
            jdbc.update("UPDATE customer SET status = ? WHERE id = ?", status, id);
        }
        return id;
    }

    private long newVehicle(long shop, long customer, String plate) {
        return insertAndGetId("INSERT INTO vehicle (shop_id, customer_id, plate_number, created_at, updated_at) VALUES (?, ?, ?, ?, ?)",
            shop, customer, plate, LocalDateTime.now(), LocalDateTime.now());
    }

    private void newRecord(long vehicle, LocalDate date, String type, String source) {
        jdbc.update("INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, "
            + "record_type, source, staff_id, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, NOW(), NOW())",
            shopA, vehicle, itemA, UUID.randomUUID().toString(), date, type, source, owner);
    }

    private long newReservation(long vehicle, LocalDateTime at, String status) {
        long id = insertAndGetId("INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, assignee_staff_id, created_by_staff_id, "
            + "created_at, updated_at) VALUES (?, ?, ?, 'RESERVED', ?, ?, NOW(), NOW())", shopA, vehicle, at, owner, owner);
        if (!"RESERVED".equals(status)) {
            jdbc.update("UPDATE reservation SET status = ? WHERE id = ?", status, id);
        }
        return id;
    }

    private long newContact(long shop, long customer, String result, String memo) {
        long staff = shop == shopA ? owner : ownerB;
        return insertAndGetId("INSERT INTO contact_log (shop_id, customer_id, result, memo, contacted_at, staff_id, created_at) "
            + "VALUES (?, ?, ?, ?, ?, ?, NOW())", shop, customer, result, memo, LocalDateTime.now(), staff);
    }

    private String contactMemo(long contact) {
        return jdbc.queryForObject("SELECT memo FROM contact_log WHERE id = ?", String.class, contact);
    }

    private void newRecordWithMemo(long vehicle, LocalDate date, String memo) {
        jdbc.update("INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, "
            + "record_type, source, staff_id, memo, created_at, updated_at) VALUES (?, ?, ?, ?, ?, 'REPLACE', 'SHOP', ?, ?, NOW(), NOW())",
            shopA, vehicle, itemA, UUID.randomUUID().toString(), date, owner, memo);
    }

    private String customerStatus(long customer) {
        return jdbc.queryForObject("SELECT status FROM customer WHERE id = ?", String.class, customer);
    }

    private String plate(long vehicle) {
        return jdbc.queryForObject("SELECT plate_number FROM vehicle WHERE id = ?", String.class, vehicle);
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
