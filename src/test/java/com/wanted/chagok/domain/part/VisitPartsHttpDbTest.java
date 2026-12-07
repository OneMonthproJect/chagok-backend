package com.wanted.chagok.domain.part;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.wanted.chagok.global.config.ClockConfig;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.time.LocalDate;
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
 * P2-E4 2차 API 83·84·12 {@code parts}를 시연 시드 계정으로 로그인해 실제 HTTP로 부른다 (chagok-docs#335 계약 issuecomment-7396500191,
 * chagok-backend#235). 보안 필터·JWT·Controller·Service·MySQL(V8 표·제약)이 모두 연결된다.
 *
 * <p>보는 것: 요청·응답 JSON(수량은 숫자, 83·84 같은 모양), 12 저장과 재고의 같은 트랜잭션(재고 부족 409 + {@code details}, 기록·사용 줄이
 * 남지 않음 — 실제 롤백은 {@code VisitPartsDbTest}), 84 보정·멱등, 부품 {@code version} 유지, 82 이력의 차량 번호·방문 키, 형식 400의 {@code fieldErrors} 칸 이름, 정비소 격리(다른
 * 정비소의 방문·{@code partId}는 404). 역할(401·403)은 {@code EndpointGuardTest}, 동시 출고·교착은 {@code VisitPartsDbTest}가 본다.
 *
 * <p>시드와 만든 행은 테스트 트랜잭션 안에서 롤백된다. 빈 MySQL이 필요하다({@code ./gradlew dbTest}, CI db-test).
 */
@Tag("db")
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class VisitPartsHttpDbTest {

    private static final FileSystemResource SEED = new FileSystemResource("db/seed/demo_seed.sql");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private jakarta.persistence.EntityManager em;

    private JdbcTemplate jdbc;
    private LocalDate today;
    private long shopA;
    private String ownerA;
    private String mechA;
    private String ownerB;
    private long vehicle;
    private long oil;

    @BeforeEach
    void applySeedAndLogin() throws Exception {
        jdbc = new JdbcTemplate(dataSource);
        Connection connection = DataSourceUtils.getConnection(dataSource);
        ScriptUtils.executeSqlScript(connection, new EncodedResource(SEED, StandardCharsets.UTF_8));
        com.wanted.chagok.global.auth.TestTermsAgreement.agreeAllOwners(jdbc);
        today = LocalDate.now(ClockConfig.SEOUL);

        shopA = jdbc.queryForObject("SELECT id FROM shop WHERE name = '차곡카센터'", Long.class);
        // 시드(#259)는 A 정비소 재고·사용 부품을 갖고 있다. 이 시험은 자기가 만든 부품·방문의 재고 변화와 사용 줄 수를 정확히 비교하므로
        // 시드 재고는 시험 트랜잭션 안에서 지우고 시작한다(끝나면 롤백). 시드 재고 자체의 모양은 DemoSeedBoostTest가 본다
        jdbc.update("DELETE FROM maintenance_part_usage WHERE shop_id = ?", shopA);
        jdbc.update("DELETE FROM stock_movement WHERE shop_id = ?", shopA);
        jdbc.update("DELETE FROM part WHERE shop_id = ?", shopA);
        ownerA = login("owner_a");
        mechA = login("mech_a");
        ownerB = login("owner_b");
        vehicle = jdbc.queryForObject("SELECT id FROM vehicle WHERE shop_id = ? AND plate_number = '12가0001'", Long.class, shopA);
        oil = jdbc.queryForObject("SELECT id FROM service_item WHERE shop_id = ? AND code = 'ENGINE_OIL'", Long.class, shopA);
    }

    @Test
    @DisplayName("12 parts → 83 → 84 → 82: 재고가 기록과 함께 줄고, 수량은 JSON 숫자, 83·84는 같은 모양, 보정·멱등, 부품 version은 0 그대로, 82에 차량 번호·방문 키")
    void saveReadCorrectHistory() throws Exception {
        long oilPart = createPart(ownerA, "VP-OIL", "엔진오일 5W-30", "L", "10");
        long bolt = createPart(ownerA, "VP-BOLT", "볼트", "EA", "4");

        String visit = saveVisit(mechA, "[{\"partId\":" + oilPart + ",\"quantity\":2.5,\"source\":\"STOCK\"},"
            + "{\"partId\":" + bolt + ",\"quantity\":3,\"source\":\"EXTERNAL\"}]")
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String visitKey = JsonPath.read(visit, "$.data.visitKey");

        assertThat(stock(oilPart)).isEqualByComparingTo("7.5");
        assertThat(stock(bolt)).isEqualByComparingTo("4"); // EXTERNAL은 재고를 바꾸지 않는다
        mvc.perform(get("/api/vehicles/" + vehicle + "/visits/" + visitKey + "/parts").header("Authorization", mechA))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.visitKey").value(visitKey))
            .andExpect(jsonPath("$.data.parts", hasSize(2)))
            .andExpect(jsonPath("$.data.parts[0].partId").value(oilPart))
            .andExpect(jsonPath("$.data.parts[0].partNo").value("VP-OIL"))
            .andExpect(jsonPath("$.data.parts[0].unit").value("L"))
            .andExpect(jsonPath("$.data.parts[0].quantity").value(2.5))
            .andExpect(jsonPath("$.data.parts[0].source").value("STOCK"))
            .andExpect(jsonPath("$.data.parts[1].source").value("EXTERNAL"));

        // 84: 늘리면 더 쓰고, 같은 요청을 다시 보내면 변화 없음, 응답은 83과 같은 모양
        String edit = "{\"parts\":[{\"partId\":" + oilPart + ",\"quantity\":4,\"source\":\"STOCK\"}]}";
        putParts(mechA, visitKey, edit).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.visitKey").value(visitKey))
            .andExpect(jsonPath("$.data.parts", hasSize(1)))
            .andExpect(jsonPath("$.data.parts[0].quantity").value(4));
        assertThat(stock(oilPart)).isEqualByComparingTo("6");
        putParts(mechA, visitKey, edit).andExpect(status().isOk());
        assertThat(stock(oilPart)).isEqualByComparingTo("6");

        // 82 이력: 최신순 — 보정(−1.5) 하나뿐(두 번째 84는 차이 0), 그 아래 정비 사용(−2.5), INITIAL. 차량 번호·방문 키가 붙는다
        mvc.perform(get("/api/parts/" + oilPart + "/movements").header("Authorization", ownerA))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.totalElements").value(3))
            .andExpect(jsonPath("$.data.items[0].type").value("MAINTENANCE_CORRECTION"))
            .andExpect(jsonPath("$.data.items[0].delta").value(-1.5))
            .andExpect(jsonPath("$.data.items[0].plateNumber").value("12가0001"))
            .andExpect(jsonPath("$.data.items[0].visitKey").value(visitKey))
            .andExpect(jsonPath("$.data.items[0].vehicleId").value(vehicle))
            .andExpect(jsonPath("$.data.items[1].type").value("MAINTENANCE_OUT"))
            .andExpect(jsonPath("$.data.items[1].delta").value(-2.5))
            .andExpect(jsonPath("$.data.items[2].type").value("INITIAL"))
            .andExpect(jsonPath("$.data.items[2].plateNumber").value(org.hamcrest.Matchers.nullValue()));

        // 정비 차감·보정은 version을 올리지 않는다(확정값 4) — 사장이 열어 둔 화면의 수정·입출고가 409가 되지 않는다
        mvc.perform(get("/api/parts/" + oilPart).header("Authorization", ownerA))
            .andExpect(jsonPath("$.data.version").value(0))
            .andExpect(jsonPath("$.data.currentQuantity").value(6));

        // 빈 목록은 모두 지우고 STOCK분이 돌아온다
        putParts(ownerA, visitKey, "{\"parts\":[]}").andExpect(status().isOk())
            .andExpect(jsonPath("$.data.parts", hasSize(0)));
        assertThat(stock(oilPart)).isEqualByComparingTo("10");
    }

    @Test
    @DisplayName("12 parts 재고 부족: 409 INSUFFICIENT_STOCK + details {partId, available}, 사용 줄·재고가 그대로다")
    void insufficientStock_response() throws Exception {
        long part = createPart(ownerA, "VP-LOW", "부족 부품", "EA", "2");
        saveVisit(mechA, "[{\"partId\":" + part + ",\"quantity\":3,\"source\":\"STOCK\"}]")
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("INSUFFICIENT_STOCK"))
            .andExpect(jsonPath("$.error.details.partId").value(part))
            .andExpect(jsonPath("$.error.details.available").value(2));

        // 정비 기록까지 함께 취소되는지(부분 저장 없음)는 시험 전체가 한 트랜잭션인 이 클래스가 아니라 VisitPartsDbTest가 본다
        em.flush();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM maintenance_part_usage WHERE shop_id = ?", Long.class, shopA)).isZero();
        assertThat(stock(part)).isEqualByComparingTo("2");
    }

    @Test
    @DisplayName("형식 400: 출처 값·수량 0·EA 소수·같은 partId·21개·partId 누락은 fieldErrors 칸 이름(parts[i].…)으로 알린다")
    void formatErrors() throws Exception {
        long ea = createPart(ownerA, "VP-EA", "개수 부품", "EA", "10");

        saveVisit(ownerA, "[{\"partId\":" + ea + ",\"quantity\":1,\"source\":\"BAD\"}]")
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("parts[0].source"));
        saveVisit(ownerA, "[{\"partId\":" + ea + ",\"quantity\":0,\"source\":\"STOCK\"}]")
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("parts[0].quantity"));
        saveVisit(ownerA, "[{\"partId\":" + ea + ",\"quantity\":1.5,\"source\":\"STOCK\"}]")
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("parts[0].quantity"));
        saveVisit(ownerA, "[{\"partId\":" + ea + ",\"quantity\":1,\"source\":\"STOCK\"},"
            + "{\"partId\":" + ea + ",\"quantity\":2,\"source\":\"STOCK\"}]")
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("parts[1].partId"));
        saveVisit(ownerA, "[{\"quantity\":1,\"source\":\"STOCK\"}]")
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("parts[0].partId"));
        StringBuilder many = new StringBuilder("[");
        for (int i = 0; i < 21; i++) {
            many.append(i == 0 ? "" : ",").append("{\"partId\":").append(ea + i).append(",\"quantity\":1,\"source\":\"EXTERNAL\"}");
        }
        saveVisit(ownerA, many.append("]").toString()).andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("parts"));
        assertThat(stock(ea)).isEqualByComparingTo("10");
    }

    @Test
    @DisplayName("정비소 격리: 다른 정비소 토큰으로 83·84는 404, 다른 정비소 partId를 넣은 12·84도 404 — 재고·사용 줄은 그대로")
    void isolation() throws Exception {
        long mine = createPart(ownerA, "VP-MINE", "내 부품", "EA", "10");
        long foreign = createPart(ownerB, "VP-FOREIGN", "남의 부품", "EA", "10");
        String visitKey = JsonPath.read(saveVisit(ownerA, "[{\"partId\":" + mine + ",\"quantity\":2,\"source\":\"STOCK\"}]")
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8), "$.data.visitKey");

        mvc.perform(get("/api/vehicles/" + vehicle + "/visits/" + visitKey + "/parts").header("Authorization", ownerB))
            .andExpect(status().isNotFound());
        putParts(ownerB, visitKey, "{\"parts\":[]}").andExpect(status().isNotFound());
        // 형식 400이 소유 404보다 먼저(계약 4장·08 0.1): 다른 정비소 토큰이어도 parts[i] 형식이 틀리면 400
        putParts(ownerB, visitKey, "{\"parts\":[{\"partId\":" + mine + ",\"quantity\":1,\"source\":\"BAD\"}]}")
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.fieldErrors[0].field").value("parts[0].source"));
        putParts(ownerA, visitKey, "{\"parts\":[{\"partId\":" + foreign + ",\"quantity\":1,\"source\":\"STOCK\"}]}")
            .andExpect(status().isNotFound());
        saveVisit(ownerA, "[{\"partId\":" + foreign + ",\"quantity\":1,\"source\":\"STOCK\"}]").andExpect(status().isNotFound());
        // 형식이 틀린 방문 키는 400, 이 차량에 없는 방문 키는 404
        mvc.perform(get("/api/vehicles/" + vehicle + "/visits/not-a-uuid/parts").header("Authorization", ownerA))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.fieldErrors[0].field").value("visitKey"));
        mvc.perform(get("/api/vehicles/" + vehicle + "/visits/00000000-0000-4000-8000-0000000000aa/parts")
                .header("Authorization", ownerA))
            .andExpect(status().isNotFound());

        assertThat(stock(mine)).isEqualByComparingTo("8");
        assertThat(stock(foreign)).isEqualByComparingTo("10");
        mvc.perform(get("/api/vehicles/" + vehicle + "/visits/" + visitKey + "/parts").header("Authorization", ownerA))
            .andExpect(jsonPath("$.data.parts", hasSize(1)));
    }

    // ------------------------------------------------------------------ 도우미

    private BigDecimal stock(long partId) {
        em.flush();
        em.clear();
        return jdbc.queryForObject("SELECT current_quantity FROM part WHERE id = ?", BigDecimal.class, partId);
    }

    private long createPart(String token, String partNo, String name, String unit, String initial) throws Exception {
        String body = mvc.perform(post("/api/parts").header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                .content("{\"partNo\":\"" + partNo + "\",\"name\":\"" + name + "\",\"category\":\"ETC\",\"unit\":\"" + unit
                    + "\",\"initialQuantity\":" + initial + ",\"safetyQuantity\":0}"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        detach();
        return JsonPath.<Number>read(body, "$.data.partId").longValue();
    }

    /**
     * 시험 전체가 한 트랜잭션이라 앞 요청이 읽은 {@code Part}가 영속성 컨텍스트에 남는다. 정비 사용은 현재고를 벌크 UPDATE로 바꾸므로(운영 요청은
     * 요청마다 새 컨텍스트라 문제없다) 다음 요청이 옛 값을 보지 않게 요청마다 비운다.
     */
    private void detach() {
        em.flush();
        em.clear();
    }

    private ResultActions saveVisit(String token, String partsJson) throws Exception {
        ResultActions result = mvc.perform(post("/api/vehicles/" + vehicle + "/visits").header("Authorization", token)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"visitDate\":\"" + today + "\",\"mileage\":55000,\"records\":[{\"itemId\":" + oil
                + ",\"type\":\"REPLACE\"}],\"parts\":" + partsJson + "}"));
        detach();
        return result;
    }

    private ResultActions putParts(String token, String visitKey, String json) throws Exception {
        ResultActions result = mvc.perform(put("/api/vehicles/" + vehicle + "/visits/" + visitKey + "/parts")
            .header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(json));
        detach();
        return result;
    }

    private String login(String loginId) throws Exception {
        String body = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"loginId\":\"" + loginId + "\",\"password\":\"1234\"}"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return "Bearer " + JsonPath.<String>read(body, "$.data.accessToken");
    }
}
