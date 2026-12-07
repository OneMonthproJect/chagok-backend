package com.wanted.chagok.domain.part;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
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
 * P2-E4 재고 1단계 API 75~82를 시연 시드 계정으로 로그인해 실제 HTTP로 부른다 (chagok-docs#335 계약 issuecomment-7396500191,
 * 빈칸 확정 issuecomment-7397530498, chagok-backend#235). 보안 필터·JWT·Controller·Service·MySQL(V8 표·제약)이 모두 연결된다.
 *
 * <p>보는 것: 정비소 격리(다른 정비소 {@code partId}는 없는 id와 같은 404, 목록 섞임 없음, 본문 {@code shopId} 무시 — X 계열),
 * 확인 순서(400 형식 → 404 소유 → 409 version → 409 상태 → 409 재고 부족·400 상한), 재고 부족 {@code details}, 사용 안 함 부품,
 * 품번 중복(대소문자 무시), 82 기간. 역할(77~81 사장만)은 {@code EndpointGuardTest}가 본다. 동시 출고는 {@code PartMoveConcurrencyDbTest}.
 *
 * <p>시드에는 부품이 없어(07 시드표 변경 없음) 각 시험이 77로 만든다. 시드와 만든 행은 테스트 트랜잭션 안에서 롤백된다.
 * 빈 MySQL이 필요하다({@code ./gradlew dbTest}, CI db-test).
 */
@Tag("db")
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class PartHttpDbTest {

    private static final FileSystemResource SEED = new FileSystemResource("db/seed/demo_seed.sql");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private DataSource dataSource;

    private JdbcTemplate jdbc;
    private String ownerA;
    private String ownerB;
    private String mechA;
    private long shopA;
    private long shopB;

    @BeforeEach
    void applySeedAndLogin() throws Exception {
        jdbc = new JdbcTemplate(dataSource);
        Connection connection = DataSourceUtils.getConnection(dataSource);
        ScriptUtils.executeSqlScript(connection, new EncodedResource(SEED, StandardCharsets.UTF_8));
        com.wanted.chagok.global.auth.TestTermsAgreement.agreeAllOwners(jdbc);

        shopA = jdbc.queryForObject("SELECT id FROM shop WHERE name = '차곡카센터'", Long.class);
        shopB = jdbc.queryForObject("SELECT id FROM shop WHERE name = '바른카센터'", Long.class);
        // 시드(#259)는 A 정비소 재고(정상·부족·품절·EA·L)를 갖고 있다. 이 시험은 자기가 만든 부품만으로 목록·필터 경계를 정확히 비교하므로
        // 시드 재고는 시험 트랜잭션 안에서 지우고 시작한다(끝나면 롤백). 시드 재고 자체의 모양은 DemoSeedBoostTest가 본다
        jdbc.update("DELETE FROM maintenance_part_usage WHERE shop_id = ?", shopA);
        jdbc.update("DELETE FROM stock_movement WHERE shop_id = ?", shopA);
        jdbc.update("DELETE FROM part WHERE shop_id = ?", shopA);
        ownerA = login("owner_a");
        ownerB = login("owner_b");
        mechA = login("mech_a");
    }

    // ------------------------------------------------------------------ 77·76·75·82 기본 흐름

    @Test
    @DisplayName("77 등록 → 76 상세(정비사도) → 82 INITIAL 한 줄: 수량은 JSON 숫자, 재고 상태는 서버 판정, 공백은 지워 저장")
    void createThenRead() throws Exception {
        long part = create(ownerA, "  EO-5W30  ", "엔진오일 5W-30", "OIL", "L", "12.50", "5");

        mvc.perform(get("/api/parts/" + part).header("Authorization", mechA))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.partNo").value("EO-5W30"))
            .andExpect(jsonPath("$.data.unit").value("L"))
            .andExpect(jsonPath("$.data.currentQuantity").value(12.5))
            .andExpect(jsonPath("$.data.safetyQuantity").value(5))
            .andExpect(jsonPath("$.data.stockStatus").value("OK"))
            .andExpect(jsonPath("$.data.active").value(true))
            .andExpect(jsonPath("$.data.version").value(0))
            .andExpect(jsonPath("$.data.lastInAt").isNotEmpty());

        mvc.perform(get("/api/parts/" + part + "/movements").header("Authorization", mechA))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.totalElements").value(1))
            .andExpect(jsonPath("$.data.items[0].type").value("INITIAL"))
            .andExpect(jsonPath("$.data.items[0].beforeQuantity").value(0))
            .andExpect(jsonPath("$.data.items[0].afterQuantity").value(12.5))
            .andExpect(jsonPath("$.data.items[0].staffName").value("박사장"));
        assertThat(jdbc.queryForObject("SELECT shop_id FROM part WHERE id = ?", Long.class, part)).isEqualTo(shopA);
    }

    @Test
    @DisplayName("75 검색은 품번·이름 대소문자 무시, 재고 상태 필터 OUT·LOW·OK 경계, 사용 안 함은 active=false로만 보인다")
    void listFilters() throws Exception {
        long oil = create(ownerA, "EO-1", "엔진오일", "OIL", "L", "0", "2");
        long filter = create(ownerA, "of-2", "오일필터", "FILTER", "EA", "2", "2");
        long pad = create(ownerA, "BP-3", "브레이크 패드", "BRAKE", "EA", "9", "2");
        long retired = create(ownerA, "BP-9", "폐기할 패드", "BRAKE", "EA", "1", "0");
        long noSafety = create(ownerA, "WS-1", "워셔액", "CONSUMABLE", "L", "1", "0"); // 안전재고 0 + 현재고 > 0 → OK (StockStatus.of와 같은 경계)
        postJson("/api/parts/" + retired + "/deactivate", ownerA, "{\"version\":0}").andExpect(status().isOk());

        listIds("q=OF-", ownerA).andExpect(jsonPath("$.data.items", hasSize(1)))
            .andExpect(jsonPath("$.data.items[0].partId").value(filter));
        listIds("stock=OUT", ownerA).andExpect(jsonPath("$.data.items[*].partId").value(org.hamcrest.Matchers.contains(
            (int) oil)));
        listIds("stock=LOW", ownerA).andExpect(jsonPath("$.data.items[*].partId").value(org.hamcrest.Matchers.contains(
            (int) filter)));
        listIds("stock=OK", ownerA).andExpect(jsonPath("$.data.items[*].partId").value(org.hamcrest.Matchers.contains(
            (int) pad, (int) noSafety)));
        mvc.perform(get("/api/parts/" + noSafety).header("Authorization", ownerA))
            .andExpect(jsonPath("$.data.stockStatus").value("OK"));
        listIds("category=BRAKE", ownerA).andExpect(jsonPath("$.data.items", hasSize(1)));
        listIds("active=false", ownerA).andExpect(jsonPath("$.data.items[*].partId").value(org.hamcrest.Matchers.contains(
            (int) retired)));
        listIds("stock=SOMETIMES", ownerA).andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("stock"));
    }

    // ------------------------------------------------------------------ 정비소 격리

    @Test
    @DisplayName("X: B 정비소 부품을 A 토큰으로 76·78·79·80·81·82 하면 모두 없는 id와 같은 404이고 B 부품은 그대로다")
    void isolationByPartId() throws Exception {
        long bPart = create(ownerB, "B-1", "B 부품", "ETC", "EA", "3", "0");

        for (String path : new String[] {"", "/movements"}) {
            mvc.perform(get("/api/parts/" + bPart + path).header("Authorization", ownerA))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
            mvc.perform(get("/api/parts/999999999" + path).header("Authorization", ownerA))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        }
        mvc.perform(patch("/api/parts/" + bPart).header("Authorization", ownerA).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"가로채기\",\"version\":0}"))
            .andExpect(status().isNotFound());
        postJson("/api/parts/" + bPart + "/deactivate", ownerA, "{\"version\":0}").andExpect(status().isNotFound());
        postJson("/api/parts/" + bPart + "/activate", ownerA, "{\"version\":0}").andExpect(status().isNotFound());
        postJson("/api/parts/" + bPart + "/movements", ownerA, "{\"type\":\"DISPOSE\",\"quantity\":1,\"version\":0}")
            .andExpect(status().isNotFound()).andExpect(jsonPath("$.error.code").value("NOT_FOUND"));

        assertThat(jdbc.queryForMap("SELECT name, current_quantity, active, version FROM part WHERE id = ?", bPart))
            .containsEntry("name", "B 부품").containsEntry("active", true).containsEntry("version", 0);
        assertThat(jdbc.queryForObject("SELECT current_quantity FROM part WHERE id = ?", java.math.BigDecimal.class, bPart))
            .isEqualByComparingTo("3");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stock_movement WHERE part_id = ?", Integer.class, bPart))
            .isEqualTo(1);
    }

    @Test
    @DisplayName("X: 목록은 토큰의 정비소 부품만(같은 품번이 두 정비소에 있어도 섞이지 않음), 77 본문 shopId는 읽지 않는다")
    void isolationInListAndBody() throws Exception {
        long aPart = create(ownerA, "SAME-1", "A 부품", "ETC", "EA", "1", "0");
        long bPart = create(ownerB, "SAME-1", "B 부품", "ETC", "EA", "1", "0");

        listIds("q=SAME", ownerA).andExpect(jsonPath("$.data.totalElements").value(1))
            .andExpect(jsonPath("$.data.items[0].partId").value(aPart));
        listIds("q=SAME", ownerB).andExpect(jsonPath("$.data.totalElements").value(1))
            .andExpect(jsonPath("$.data.items[0].partId").value(bPart));

        String body = postJson("/api/parts", ownerA, "{\"partNo\":\"X8-1\",\"name\":\"본문 정비소\",\"category\":\"ETC\","
                + "\"unit\":\"EA\",\"initialQuantity\":1,\"safetyQuantity\":0,\"shopId\":" + shopB + "}")
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        long created = JsonPath.<Number>read(body, "$.data.partId").longValue();
        assertThat(jdbc.queryForObject("SELECT shop_id FROM part WHERE id = ?", Long.class, created)).isEqualTo(shopA);
    }

    // ------------------------------------------------------------------ 확인 순서·재고 부족·상한

    @Test
    @DisplayName("81 확인 순서: 형식 400(다른 정비소 id여도) → 404 → version 409 → 재고 부족 409(details partId·available)")
    void moveCheckOrder() throws Exception {
        long aPart = create(ownerA, "ORD-1", "순서 부품", "ETC", "EA", "2", "0");
        long bPart = create(ownerB, "ORD-B", "B 순서 부품", "ETC", "EA", "2", "0");

        // 형식이 틀리면 소유를 보기 전에 400 (EA 단위를 모르는 다른 정비소 id에도 단위와 무관한 검사는 한다)
        postJson("/api/parts/" + bPart + "/movements", ownerA, "{\"type\":\"STEAL\",\"quantity\":1,\"version\":0}")
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.fieldErrors[0].field").value("type"));
        // 형식이 맞으면 version이 틀려도 남의 부품은 404
        postJson("/api/parts/" + bPart + "/movements", ownerA, "{\"type\":\"DISPOSE\",\"quantity\":1,\"version\":7}")
            .andExpect(status().isNotFound());
        // 내 부품: version이 틀리면 재고가 모자라도 version 409가 먼저
        postJson("/api/parts/" + aPart + "/movements", ownerA, "{\"type\":\"DISPOSE\",\"quantity\":5,\"version\":7}")
            .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code").value("CONCURRENT_MODIFICATION"));
        // EA는 정수만
        postJson("/api/parts/" + aPart + "/movements", ownerA, "{\"type\":\"DISPOSE\",\"quantity\":1.5,\"version\":0}")
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.fieldErrors[0].field").value("quantity"));
        // 재고 부족
        postJson("/api/parts/" + aPart + "/movements", ownerA, "{\"type\":\"DISPOSE\",\"quantity\":5,\"version\":0}")
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("INSUFFICIENT_STOCK"))
            .andExpect(jsonPath("$.error.details.partId").value(aPart))
            .andExpect(jsonPath("$.error.details.available").value(2));

        assertThat(jdbc.queryForObject("SELECT current_quantity FROM part WHERE id = ?", java.math.BigDecimal.class, aPart))
            .isEqualByComparingTo("2");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stock_movement WHERE part_id = ?", Integer.class, aPart))
            .isEqualTo(1);
    }

    @Test
    @DisplayName("81 정상: 출고·입고·실사 조정이 현재고·version·lastInAt·이력을 맞게 바꾸고, 상한 99,999.99 초과는 400 quantity")
    void moveUpdatesStock() throws Exception {
        long part = create(ownerA, "MV-1", "와이퍼", "CONSUMABLE", "EA", "10", "3");

        postJson("/api/parts/" + part + "/movements", ownerA, "{\"type\":\"DISPOSE\",\"quantity\":8,\"memo\":\"파손\",\"version\":0}")
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.part.currentQuantity").value(2))
            .andExpect(jsonPath("$.data.part.stockStatus").value("LOW"))
            .andExpect(jsonPath("$.data.part.version").value(1))
            .andExpect(jsonPath("$.data.movement.type").value("DISPOSE"))
            .andExpect(jsonPath("$.data.movement.delta").value(-8))
            .andExpect(jsonPath("$.data.movement.memo").value("파손"))
            .andExpect(jsonPath("$.data.movement.staffName").value("박사장"));
        postJson("/api/parts/" + part + "/movements", ownerA, "{\"type\":\"STOCKTAKE\",\"quantity\":0,\"version\":1}")
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.part.currentQuantity").value(0))
            .andExpect(jsonPath("$.data.part.stockStatus").value("OUT"))
            .andExpect(jsonPath("$.data.movement.delta").value(-2));
        postJson("/api/parts/" + part + "/movements", ownerA, "{\"type\":\"PURCHASE_IN\",\"quantity\":0,\"version\":2}")
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.fieldErrors[0].field").value("quantity"));
        postJson("/api/parts/" + part + "/movements", ownerA, "{\"type\":\"PURCHASE_IN\",\"quantity\":20,\"version\":2}")
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.part.currentQuantity").value(20))
            .andExpect(jsonPath("$.data.part.version").value(3));
        // 수량 칸만으로는 상한 안이지만 현재고(20)와 합치면 넘는다 → 400 quantity, 현재고·이력 그대로
        postJson("/api/parts/" + part + "/movements", ownerA, "{\"type\":\"PURCHASE_IN\",\"quantity\":99999.99,\"version\":3}")
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.fieldErrors[0].field").value("quantity"));

        mvc.perform(get("/api/parts/" + part + "/movements").header("Authorization", ownerA))
            .andExpect(jsonPath("$.data.totalElements").value(4))
            .andExpect(jsonPath("$.data.items[0].type").value("PURCHASE_IN"))
            .andExpect(jsonPath("$.data.items[3].type").value("INITIAL"));
    }

    @Test
    @DisplayName("81 현재고와 같은 실사 조정: 증감 0 이력을 남기고 version을 올린다 — 같은 요청을 다시 보내면 409(빈칸 확정 14)")
    void stocktakeWithoutChangeBumpsVersion() throws Exception {
        long part = create(ownerA, "ST-0", "실사 부품", "ETC", "EA", "5", "0");

        postJson("/api/parts/" + part + "/movements", ownerA, "{\"type\":\"STOCKTAKE\",\"quantity\":5,\"version\":0}")
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.part.currentQuantity").value(5))
            .andExpect(jsonPath("$.data.part.version").value(1))
            .andExpect(jsonPath("$.data.movement.delta").value(0));
        postJson("/api/parts/" + part + "/movements", ownerA, "{\"type\":\"STOCKTAKE\",\"quantity\":5,\"version\":0}")
            .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code").value("CONCURRENT_MODIFICATION"));
        mvc.perform(get("/api/parts/" + part).header("Authorization", ownerA))
            .andExpect(jsonPath("$.data.version").value(1));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stock_movement WHERE part_id = ? AND type = 'STOCKTAKE'",
            Integer.class, part)).isEqualTo(1);
    }

    // ------------------------------------------------------------------ 사용 안 함·수정·품번 중복

    @Test
    @DisplayName("79 사용 안 함 뒤: 들이는 입출고는 409 상태, 줄이는 입출고는 된다, 다시 79는 409, 80으로 되돌린다, 78은 된다")
    void deactivatedPart() throws Exception {
        long part = create(ownerA, "OFF-1", "단종 필터", "FILTER", "EA", "4", "0");

        postJson("/api/parts/" + part + "/deactivate", ownerA, "{\"version\":0}")
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.active").value(false))
            .andExpect(jsonPath("$.data.version").value(1));
        postJson("/api/parts/" + part + "/deactivate", ownerA, "{\"version\":1}")
            .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code").value("INVALID_STATUS_TRANSITION"));
        postJson("/api/parts/" + part + "/movements", ownerA, "{\"type\":\"PURCHASE_IN\",\"quantity\":1,\"version\":1}")
            .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code").value("INVALID_STATUS_TRANSITION"));
        postJson("/api/parts/" + part + "/movements", ownerA, "{\"type\":\"SUPPLIER_RETURN\",\"quantity\":4,\"version\":1}")
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.part.currentQuantity").value(0));
        mvc.perform(patch("/api/parts/" + part).header("Authorization", ownerA).contentType(MediaType.APPLICATION_JSON)
                .content("{\"location\":\"창고 B\",\"version\":2}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.location").value("창고 B"));
        postJson("/api/parts/" + part + "/activate", ownerA, "{\"version\":3}")
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.active").value(true));
    }

    @Test
    @DisplayName("78: 선택 칸 \"\"는 비움, 단위는 바꿀 수 없어 400 unit, 품번 중복은 대소문자 무시 409 CONFLICT(77·78 모두), 빈 수정 400 body·같은 값 200 version 그대로")
    void updateAndDuplicatePartNo() throws Exception {
        long first = create(ownerA, "dup-1", "첫 부품", "ETC", "EA", "1", "0");
        long second = create(ownerA, "DUP-2", "둘째 부품", "ETC", "EA", "1", "0");

        postJson("/api/parts", ownerA, "{\"partNo\":\"DUP-1\",\"name\":\"겹침\",\"category\":\"ETC\",\"unit\":\"EA\","
                + "\"initialQuantity\":0,\"safetyQuantity\":0}")
            .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code").value("CONFLICT"));
        mvc.perform(patch("/api/parts/" + second).header("Authorization", ownerA).contentType(MediaType.APPLICATION_JSON)
                .content("{\"partNo\":\"Dup-1\",\"version\":0}"))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code").value("CONFLICT"));
        mvc.perform(patch("/api/parts/" + first).header("Authorization", ownerA).contentType(MediaType.APPLICATION_JSON)
                .content("{\"unit\":\"L\",\"version\":0}"))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.fieldErrors[0].field").value("unit"));

        mvc.perform(patch("/api/parts/" + first).header("Authorization", ownerA).contentType(MediaType.APPLICATION_JSON)
                .content("{\"manufacturer\":\"보쉬\",\"version\":0}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.manufacturer").value("보쉬"));
        mvc.perform(patch("/api/parts/" + first).header("Authorization", ownerA).contentType(MediaType.APPLICATION_JSON)
                .content("{\"manufacturer\":\"\",\"version\":1}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.manufacturer").value(org.hamcrest.Matchers.nullValue()))
            .andExpect(jsonPath("$.data.name").value("첫 부품"));
        // 자기 품번을 대소문자만 바꿔 저장하는 것은 중복이 아니다
        mvc.perform(patch("/api/parts/" + first).header("Authorization", ownerA).contentType(MediaType.APPLICATION_JSON)
                .content("{\"partNo\":\"DUP-1\",\"version\":2}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.partNo").value("DUP-1"))
            .andExpect(jsonPath("$.data.version").value(3));

        // chagok-docs#352 ❓1: 바꿀 칸이 하나도 없으면(version만) 400 body(27 선례), 값이 모두 지금과 같으면 200이고 version 그대로
        mvc.perform(patch("/api/parts/" + first).header("Authorization", ownerA).contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":3}"))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("body"))
            .andExpect(jsonPath("$.error.fieldErrors[0].reason").value("바꿀 값을 하나 이상 보내야 합니다."));
        mvc.perform(patch("/api/parts/" + first).header("Authorization", ownerA).contentType(MediaType.APPLICATION_JSON)
                .content("{\"partNo\":\"DUP-1\",\"name\":\"첫 부품\",\"version\":3}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.version").value(3));
    }

    @Test
    @DisplayName("82 기간: from > to는 400 from, 날짜 형식이 틀리면 400, 오늘을 넣으면 오늘 남긴 이력이 보인다")
    void historyPeriod() throws Exception {
        long part = create(ownerA, "HIS-1", "이력 부품", "ETC", "EA", "1", "0");
        String today = jdbc.queryForObject("SELECT DATE_FORMAT(created_at, '%Y-%m-%d') FROM stock_movement WHERE part_id = ?",
            String.class, part);

        mvc.perform(get("/api/parts/" + part + "/movements?from=2026-12-05&to=2026-12-01").header("Authorization", ownerA))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.fieldErrors[0].field").value("from"));
        mvc.perform(get("/api/parts/" + part + "/movements?from=2026-13-01").header("Authorization", ownerA))
            .andExpect(status().isBadRequest());
        mvc.perform(get("/api/parts/" + part + "/movements?from=" + today + "&to=" + today).header("Authorization", ownerA))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalElements").value(1));
        mvc.perform(get("/api/parts/" + part + "/movements?from=2000-01-01&to=2000-01-31").header("Authorization", ownerA))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalElements").value(0));
    }

    // ------------------------------------------------------------------ 도우미

    private long create(String token, String partNo, String name, String category, String unit, String initial,
                        String safety) throws Exception {
        String body = postJson("/api/parts", token, "{\"partNo\":\"" + partNo + "\",\"name\":\"" + name + "\",\"category\":\""
                + category + "\",\"unit\":\"" + unit + "\",\"initialQuantity\":" + initial + ",\"safetyQuantity\":" + safety + "}")
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return JsonPath.<Number>read(body, "$.data.partId").longValue();
    }

    private ResultActions listIds(String query, String token) throws Exception {
        return mvc.perform(get("/api/parts?" + query).header("Authorization", token));
    }

    private ResultActions postJson(String path, String token, String json) throws Exception {
        return mvc.perform(post(path).header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private String login(String loginId) throws Exception {
        String body = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"loginId\":\"" + loginId + "\",\"password\":\"1234\"}"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return "Bearer " + JsonPath.<String>read(body, "$.data.accessToken");
    }
}
