package com.wanted.chagok.domain.contact;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.wanted.chagok.global.config.ClockConfig;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

/**
 * 연락 결과 기록(API 29)·문자 초안(API 28)·대상 목록의 "연락함(날짜)"(API 14 {@code contactedAt})을 시연 시드를 적용한 DB에서 시드 계정으로
 * 로그인해 실제 HTTP로 확인한다 (08 14·8.3, 04 F-CON-01·02, N1~N9, X15, chagok-docs#263). 보안 필터·JWT·Controller·Service·실제
 * customer·maintenance·item·shop 구현과 V3의 {@code contact_log}·MySQL이 모두 연결된다. 앱 전체가 뜨므로 빈 MySQL이 필요하다
 * ({@code ./gradlew dbTest}). 시드는 {@code DemoSeedTest}와 같은 방식으로 테스트 트랜잭션 안에서 실행하고 끝나면 롤백한다.
 *
 * <p>시드에는 {@code contact_log} 4행이 있다(07 7.6: 김민수 연락함 D-3, 박철수 부재 D-10, 한가람 연락 거부 D-5, 오세훈 이미 정비함 D-45).
 * 기록 확인(N3·N6·N7·N8·N9)은 시드에 연락 기록이 없는 이영희를 대상으로 하고, 시드 행 자체는 N10이 확인한다. 날짜는 시드의 오늘
 * (서울 날짜) 기준 상대값이라 고정하지 않는다.
 */
@Tag("db")
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ContactSeedHttpDbTest {

    private static final FileSystemResource SEED = new FileSystemResource("db/seed/demo_seed.sql");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private DataSource dataSource;

    private JdbcTemplate jdbc;
    private LocalDate today;
    private String ownerA;
    private String mechA;
    private String ownerB;
    private long shopA;
    private long mechStaffId;
    private long targetCustomer;

    @BeforeEach
    void applySeedAndLogin() throws Exception {
        jdbc = new JdbcTemplate(dataSource);
        Connection connection = DataSourceUtils.getConnection(dataSource);
        ScriptUtils.executeSqlScript(connection, new EncodedResource(SEED, StandardCharsets.UTF_8));
        com.wanted.chagok.global.auth.TestTermsAgreement.agreeAllOwners(jdbc);
        com.wanted.chagok.global.auth.TestShopProfile.completeAll(jdbc);
        today = LocalDate.now(ClockConfig.SEOUL);
        shopA = jdbc.queryForObject("SELECT id FROM shop WHERE name = '차곡카센터'", Long.class);
        mechStaffId = jdbc.queryForObject("SELECT id FROM staff WHERE login_id = 'mech_a'", Long.class);
        ownerA = login("owner_a");
        mechA = login("mech_a");
        ownerB = login("owner_b");
        // 동의했고 대상(엔진오일 도래)이면서 시드에 연락 기록이 없는 고객(07 7.6: 이영희·윤하늘은 시연 중 직접 기록)
        targetCustomer = customerId("이영희");
    }

    private String login(String loginId) throws Exception {
        String body = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"loginId\":\"" + loginId + "\",\"password\":\"1234\"}"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return "Bearer " + JsonPath.<String>read(body, "$.data.accessToken");
    }

    private String targets(String token) throws Exception {
        return mvc.perform(get("/api/targets").header("Authorization", token))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private ResultActions record(String token, String json) throws Exception {
        return mvc.perform(post("/api/contacts").header("Authorization", token)
            .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private long customerId(String name) {
        return jdbc.queryForObject("SELECT id FROM customer WHERE shop_id = ? AND name = ?", Long.class, shopA, name);
    }

    private int contactCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM contact_log", Integer.class);
    }

    private void insertContact(long customerId, LocalDate date) {
        jdbc.update("INSERT INTO contact_log (shop_id, customer_id, result, memo, contacted_at, staff_id, created_at) "
            + "VALUES (?, ?, 'CONTACTED', NULL, ?, ?, ?)", shopA, customerId, date.atTime(10, 0), mechStaffId, LocalDateTime.now());
    }

    /** 대상 목록에서 targetCustomer의 첫 줄에 있는 값 */
    private String firstOfTarget(String body, String field) {
        List<String> values = JsonPath.read(body, "$.data.items[?(@.customerId==" + targetCustomer + ")]." + field);
        return values.get(0);
    }

    private List<String> contactedAtOf(String body, long customerId) {
        return JsonPath.read(body, "$.data.items[?(@.customerId==" + customerId + ")].contactedAt");
    }

    @Test
    @DisplayName("N3 결과 6개를 사장·정비사 토큰으로 기록한다: 200 contactId, contact_log에 서버 시각·토큰의 계정·정비소·결과가 저장된다")
    void recordsAllSixResultsForBothRoles() throws Exception {
        String[] results = {"RESERVED", "ABSENT", "ALREADY_DONE", "CONTACTED", "WRONG_NUMBER", "REFUSED"};
        for (int i = 0; i < results.length; i++) {
            String token = i % 2 == 0 ? ownerA : mechA;
            record(token, "{\"customerId\":" + targetCustomer + ",\"result\":\"" + results[i] + "\",\"memo\":\"메모 " + i + "\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.contactId").isNumber());
        }

        List<String> saved = jdbc.queryForList("SELECT result FROM contact_log WHERE customer_id = ? ORDER BY id", String.class, targetCustomer);
        assertThat(saved).containsExactly(results);
        assertThat(jdbc.queryForList("SELECT DISTINCT shop_id FROM contact_log", Long.class)).containsExactly(shopA);
        assertThat(jdbc.queryForList("SELECT staff_id FROM contact_log WHERE customer_id = ? ORDER BY id", Long.class, targetCustomer))
            .containsExactly(jdbc.queryForObject("SELECT id FROM staff WHERE login_id = 'owner_a'", Long.class), mechStaffId,
                jdbc.queryForObject("SELECT id FROM staff WHERE login_id = 'owner_a'", Long.class), mechStaffId,
                jdbc.queryForObject("SELECT id FROM staff WHERE login_id = 'owner_a'", Long.class), mechStaffId);
        assertThat(jdbc.queryForObject("SELECT MIN(DATE(contacted_at)) FROM contact_log WHERE customer_id = ?",
            java.sql.Date.class, targetCustomer).toLocalDate()).isEqualTo(today);
    }

    @Test
    @DisplayName("N8 14 contactedAt: 기록 없음 null → 기록하면 그 고객의 모든 차량 줄이 오늘 날짜, 다른 고객은 그대로 (결과와 관계없이)")
    void contactedAtAppearsAfterRecording() throws Exception {
        String before = targets(ownerA);
        assertThat(contactedAtOf(before, targetCustomer)).isNotEmpty().containsOnlyNulls();
        List<String> othersBefore = JsonPath.read(before, "$.data.items[?(@.customerId!=" + targetCustomer + ")].contactedAt");

        record(ownerA, "{\"customerId\":" + targetCustomer + ",\"result\":\"WRONG_NUMBER\"}").andExpect(status().isOk());

        String after = targets(ownerA);
        assertThat(contactedAtOf(after, targetCustomer)).isNotEmpty().containsOnly(today.toString());
        List<Number> others = JsonPath.read(after, "$.data.items[?(@.customerId!=" + targetCustomer + ")].customerId");
        List<String> othersAfter = JsonPath.read(after, "$.data.items[?(@.customerId!=" + targetCustomer + ")].contactedAt");
        assertThat(others).isNotEmpty();
        assertThat(othersAfter).isEqualTo(othersBefore);
    }

    @Test
    @DisplayName("N10 시드의 연락 기록 07 7.6의 4행(전체 8행 중 앞 4행): 결과·연락일·기록 계정·메모, 꼬리표는 김민수 D-3·박철수 D-10·한가람 D-5, 오세훈(D-45)·이영희·윤하늘은 없음")
    void seededContactLogs() throws Exception {
        // 전체 8행: 07 7.6의 4행 + #191 보강 4행(익명화 고객 2·일반 고객 2, DemoSeedBoostTest). 이 테스트는 7.6의 고객 4명 행만 본다
        assertThat(contactCount()).isEqualTo(8);
        long ownerAId = jdbc.queryForObject("SELECT id FROM staff WHERE login_id = 'owner_a'", Long.class);
        assertSeededContact("김민수", "CONTACTED", 3, mechStaffId, null);
        assertSeededContact("박철수", "ABSENT", 10, ownerAId, null);
        assertSeededContact("한가람", "REFUSED", 5, ownerAId, "수신 거부 요청(시연용)");
        assertSeededContact("오세훈", "ALREADY_DONE", 45, mechStaffId, null);

        String list = targets(ownerA);
        assertThat(contactedAtOf(list, customerId("김민수"))).isNotEmpty().containsOnly(today.minusDays(3).toString());
        assertThat(contactedAtOf(list, customerId("박철수"))).isNotEmpty().containsOnly(today.minusDays(10).toString());
        assertThat(contactedAtOf(list, customerId("한가람"))).isNotEmpty().containsOnly(today.minusDays(5).toString());
        assertThat(contactedAtOf(list, customerId("오세훈"))).isNotEmpty().containsOnlyNulls(); // 30일이 지나 꼬리표 없음
        assertThat(contactedAtOf(list, customerId("이영희"))).isNotEmpty().containsOnlyNulls();
        assertThat(contactedAtOf(list, customerId("윤하늘"))).isNotEmpty().containsOnlyNulls();
        // 연락 거부는 동의를 자동으로 해제하지 않는다(05 POL-112)
        assertThat(jdbc.queryForObject("SELECT consent FROM customer WHERE id = ?", Boolean.class, customerId("한가람"))).isTrue();
        // 연락 기록은 대상 판정에 쓰지 않는다: 대상 목록의 차량 줄 수는 7.5 기대값(6대) 그대로
        List<Number> vehicleIds = JsonPath.read(list, "$.data.items[*].vehicleId");
        assertThat(vehicleIds).hasSize(6);
    }

    private void assertSeededContact(String customerName, String result, int daysAgo, long staffId, String memo) {
        var row = jdbc.queryForMap("SELECT shop_id, result, memo, DATE(contacted_at) AS d, staff_id, created_at = contacted_at AS same "
            + "FROM contact_log WHERE customer_id = ?", customerId(customerName));
        assertThat(((Number) row.get("shop_id")).longValue()).isEqualTo(shopA);
        assertThat(row.get("result")).isEqualTo(result);
        assertThat(row.get("memo")).isEqualTo(memo);
        assertThat(((java.sql.Date) row.get("d")).toLocalDate()).isEqualTo(today.minusDays(daysAgo));
        assertThat(((Number) row.get("staff_id")).longValue()).isEqualTo(staffId);
        assertThat(((Number) row.get("same")).intValue()).isEqualTo(1);
    }

    @Test
    @DisplayName("N8 경계: D-29에 기록은 보이고 D-30에 기록은 null, D-3과 D-10 두 건이면 더 최근인 D-3")
    void thirtyDayBoundary() throws Exception {
        insertContact(targetCustomer, today.minusDays(29));
        assertThat(contactedAtOf(targets(ownerA), targetCustomer)).containsOnly(today.minusDays(29).toString());

        jdbc.update("DELETE FROM contact_log WHERE customer_id = ?", targetCustomer); // 이 시험 고객만(연결된 예약이 있는 다른 기록은 FK RESTRICT)
        insertContact(targetCustomer, today.minusDays(30));
        assertThat(contactedAtOf(targets(ownerA), targetCustomer)).containsOnlyNulls();

        jdbc.update("DELETE FROM contact_log WHERE customer_id = ?", targetCustomer); // 이 시험 고객만(연결된 예약이 있는 다른 기록은 FK RESTRICT)
        insertContact(targetCustomer, today.minusDays(10));
        insertContact(targetCustomer, today.minusDays(3));
        assertThat(contactedAtOf(targets(ownerA), targetCustomer)).containsOnly(today.minusDays(3).toString());
    }

    @Test
    @DisplayName("N9 연락 거부 기록은 고객의 동의를 그대로 둔다(자동 해제 없음) — 대상 목록에도 그대로 남는다")
    void refusedDoesNotChangeConsent() throws Exception {
        record(ownerA, "{\"customerId\":" + targetCustomer + ",\"result\":\"REFUSED\"}").andExpect(status().isOk());

        assertThat(jdbc.queryForObject("SELECT consent FROM customer WHERE id = ?", Boolean.class, targetCustomer)).isTrue();
        assertThat(contactedAtOf(targets(ownerA), targetCustomer)).isNotEmpty();
    }

    @Test
    @DisplayName("N7 안내 수신 미동의 고객(장미래)도 소속이 맞으면 기록된다 — 대상 목록에는 여전히 나오지 않는다")
    void notConsentedCustomerCanBeRecorded() throws Exception {
        long jang = customerId("장미래");

        record(ownerA, "{\"customerId\":" + jang + ",\"result\":\"ABSENT\"}").andExpect(status().isOk());

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM contact_log WHERE customer_id = ?", Integer.class, jang)).isEqualTo(1);
        List<Number> ids = JsonPath.read(targets(ownerA), "$.data.items[*].customerId");
        assertThat(ids).doesNotContain((int) jang, jang);
    }

    @Test
    @DisplayName("N6·X15 없는 고객·다른 정비소 고객에 기록하면 404이고 저장되지 않는다, 토큰 없이는 401")
    void isolationAndAuthentication() throws Exception {
        int baseline = contactCount(); // 시드 4행(07 7.6)
        record(ownerB, "{\"customerId\":" + targetCustomer + ",\"result\":\"ABSENT\"}")
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        record(ownerA, "{\"customerId\":999999,\"result\":\"ABSENT\"}")
            .andExpect(status().isNotFound());
        mvc.perform(post("/api/contacts").contentType(MediaType.APPLICATION_JSON)
                .content("{\"customerId\":" + targetCustomer + ",\"result\":\"ABSENT\"}"))
            .andExpect(status().isUnauthorized());

        assertThat(contactCount()).isEqualTo(baseline);
    }

    @Test
    @DisplayName("N1 대상 고객의 문자 초안(28): 200, phone 전체 번호, text에 정비소명·고객명·차량번호·항목이 있고 마지막 줄이 수신거부 안내, 정비사도 가능")
    void messageDraftForATarget() throws Exception {
        String body = targets(ownerA);
        String name = firstOfTarget(body, "customerName");
        String plate = firstOfTarget(body, "plateNumber");
        String itemName = firstOfTarget(body, "targetItems[0].name");
        String phone = jdbc.queryForObject("SELECT phone FROM customer WHERE id = ?", String.class, targetCustomer);

        for (String token : List.of(ownerA, mechA)) {
            String draft = mvc.perform(get("/api/targets/" + targetCustomer + "/message-draft").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.customerId").value(targetCustomer))
                .andExpect(jsonPath("$.data.phone").value(phone))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            String text = JsonPath.read(draft, "$.data.text");
            assertThat(text).contains("[차곡카센터]", name, plate, itemName).endsWith("수신을 원하지 않으시면 02-0000-0001로 알려 주세요");
        }
    }

    @Test
    @DisplayName("N2·X15 문자 초안(28): 미동의 고객·대상 항목이 없는 고객·없는 고객·다른 정비소 토큰은 모두 같은 404, 토큰 없이는 401")
    void messageDraftNotFound() throws Exception {
        long notConsented = customerId("장미래");
        long notATarget = customerId("최지은"); // 여유·미확인 차량뿐인 고객 (07 7.5)

        for (long id : new long[] {notConsented, notATarget, 999999L}) {
            mvc.perform(get("/api/targets/" + id + "/message-draft").header("Authorization", ownerA))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        }
        mvc.perform(get("/api/targets/" + targetCustomer + "/message-draft").header("Authorization", ownerB))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/targets/" + targetCustomer + "/message-draft"))
            .andExpect(status().isUnauthorized());
    }
}
