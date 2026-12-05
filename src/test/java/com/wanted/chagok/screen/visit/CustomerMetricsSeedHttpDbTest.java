package com.wanted.chagok.screen.visit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.wanted.chagok.global.config.ClockConfig;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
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
import org.springframework.transaction.annotation.Transactional;

/**
 * 고객 지표(F-CUS-09, 08 05·07, D-80)를 시연 시드 DB에서 <b>실제 HTTP</b>로 확인한다. 보안 필터·Controller·{@code screen/visit}·실제
 * customer·item·maintenance 구현·MySQL이 연결된다. 시드는 {@link CustomerDetailSeedHttpDbTest}와 같이 테스트 트랜잭션 안에서 넣고
 * 끝나면 롤백한다. 시드에는 외부 기록만 있는 방문(22사)이 있어 「외부만 있는 방문 제외」도 함께 본다.
 */
@Tag("db")
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class CustomerMetricsSeedHttpDbTest {

    private static final FileSystemResource SEED = new FileSystemResource("db/seed/demo_seed.sql");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private DataSource dataSource;

    private JdbcTemplate jdbc;
    private long shopA;
    private String ownerA;

    @BeforeEach
    void applySeedAndLogin() throws Exception {
        jdbc = new JdbcTemplate(dataSource);
        Connection connection = DataSourceUtils.getConnection(dataSource);
        ScriptUtils.executeSqlScript(connection, new EncodedResource(SEED, StandardCharsets.UTF_8));
        com.wanted.chagok.global.auth.TestTermsAgreement.agreeAllOwners(jdbc);
        com.wanted.chagok.global.auth.TestShopProfile.completeAll(jdbc);
        LocalDate seedToday = LocalDate.parse(jdbc.queryForObject("SELECT DATE_FORMAT(@today, '%Y-%m-%d')", String.class));
        assertThat(seedToday).as("시드의 오늘(@today)과 앱의 오늘(Asia/Seoul)").isEqualTo(LocalDate.now(ClockConfig.SEOUL));
        shopA = jdbc.queryForObject("SELECT id FROM shop WHERE name = '차곡카센터'", Long.class);
        ownerA = login("owner_a");
    }

    @Test
    @DisplayName("A 정비소 고객 전원: 05의 지표 = 07의 지표, hasUpcomingCheck = 07 차량 중 dueCount + soonCount > 0이 있는지 (D-80 조건 ②)")
    void listMatchesDetailForEveryCustomer() throws Exception {
        String list = body(get("/api/customers").param("size", "50"));
        List<Map<String, Object>> items = JsonPath.read(list, "$.data.items");
        // A 정비소 고객 27명 중 익명화 2명·비활성 1명은 목록에 나오지 않는다 (05, F-CUS-10·11)
        assertThat(items).hasSize(24);

        int upcoming = 0;
        for (Map<String, Object> item : items) {
            Object id = item.get("customerId");
            String detail = body(get("/api/customers/" + id));
            assertThat(item.get("lastVisitDate")).as("lastVisitDate 고객 " + id)
                .isEqualTo(JsonPath.read(detail, "$.data.lastVisitDate"));
            assertThat(item.get("visitCount")).as("visitCount 고객 " + id)
                .isEqualTo(JsonPath.read(detail, "$.data.visitCount"));
            assertThat(item.get("hasUpcomingCheck")).as("hasUpcomingCheck 고객 " + id)
                .isEqualTo(JsonPath.read(detail, "$.data.hasUpcomingCheck"));

            List<Integer> due = JsonPath.read(detail, "$.data.vehicles[*].dueCount");
            List<Integer> soon = JsonPath.read(detail, "$.data.vehicles[*].soonCount");
            boolean anyDueOrSoon = false;
            for (int i = 0; i < due.size(); i++) {
                anyDueOrSoon |= due.get(i) + soon.get(i) > 0;
            }
            assertThat(item.get("hasUpcomingCheck")).as("07 dueCount + soonCount 기준, 고객 " + id).isEqualTo(anyDueOrSoon);
            if (anyDueOrSoon) {
                upcoming++;
            }
        }
        // 시드가 모두 false인 채로 우연히 일치하지 않도록
        assertThat(upcoming).isGreaterThan(0);
    }

    @Test
    @DisplayName("방문 수·최근 방문일 = 서로 다른 visit_key 중 외부가 아닌 기록이 있는 방문 수·그 기록의 가장 늦은 날 (04 F-STAT-01, 05 POL-45, D-77)")
    void visitDefinitionMatchesSql() throws Exception {
        String list = body(get("/api/customers").param("size", "50"));
        List<Map<String, Object>> items = JsonPath.read(list, "$.data.items");
        int customersWithVisits = 0;
        for (Map<String, Object> item : items) {
            long id = ((Number) item.get("customerId")).longValue();
            Integer expectedCount = jdbc.queryForObject("""
                SELECT COUNT(DISTINCT r.visit_key) FROM maintenance_record r JOIN vehicle v ON v.id = r.vehicle_id
                WHERE r.shop_id = ? AND v.customer_id = ? AND r.record_type <> 'EXTERNAL'""", Integer.class, shopA, id);
            String expectedLast = jdbc.queryForObject("""
                SELECT DATE_FORMAT(MAX(r.record_date), '%Y-%m-%d') FROM maintenance_record r JOIN vehicle v ON v.id = r.vehicle_id
                WHERE r.shop_id = ? AND v.customer_id = ? AND r.record_type <> 'EXTERNAL'""", String.class, shopA, id);
            assertThat(item.get("visitCount")).as("visitCount 고객 " + id).isEqualTo(expectedCount);
            assertThat(item.get("lastVisitDate")).as("lastVisitDate 고객 " + id).isEqualTo(expectedLast);
            if (expectedCount > 0) {
                customersWithVisits++;
            }
        }
        assertThat(customersWithVisits).isGreaterThan(0);
        // 외부 기록만 있는 방문이 시드에 실제로 있어야 「제외」를 본 것이 된다
        Integer externalOnlyVisits = jdbc.queryForObject("""
            SELECT COUNT(*) FROM (SELECT visit_key FROM maintenance_record WHERE shop_id = ?
            GROUP BY visit_key HAVING SUM(record_type <> 'EXTERNAL') = 0) t""", Integer.class, shopA);
        assertThat(externalOnlyVisits).isGreaterThan(0);
    }

    private String body(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("Authorization", ownerA))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private String login(String loginId) throws Exception {
        String body = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"loginId\":\"" + loginId + "\",\"password\":\"1234\"}"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return "Bearer " + JsonPath.<String>read(body, "$.data.accessToken");
    }
}
