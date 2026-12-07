package com.wanted.chagok.seed;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.wanted.chagok.global.auth.TestShopProfile;
import com.wanted.chagok.global.auth.TestTermsAgreement;
import com.wanted.chagok.global.config.ClockConfig;
import com.wanted.chagok.screen.target.dto.BriefingResponse;
import com.wanted.chagok.screen.target.service.BriefingService;
import java.math.BigDecimal;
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
 * 시연 시드의 「서비스 사용 점검용 보강」(chagok-backend#191, 07 7.1~7.3·7.6) 모양을 시드 DB에서 확인한다.
 * 정비사 3명(퇴사 1명 포함), 이미 익명화된 고객 2명, 보관 기간 경과 고객 3종(+경계·비활성), 캘린더를 채운 예약.
 *
 * <p>시드는 테스트 트랜잭션 안에서 넣고 끝나면 롤백한다(익명화 실행도 롤백된다). id 숫자에 기대지 않고 이름·아이디로 찾는다.
 * 07 7.5 기대값(오늘 예약 3건·연락할 고객 5명·대상 6대)이 그대로인지는 {@code HomeSeedHttpDbTest}·{@code TargetSeedHttpDbTest}가 본다.
 */
@Tag("db")
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class DemoSeedBoostTest {

    private static final FileSystemResource SEED = new FileSystemResource("db/seed/demo_seed.sql");

    /** 유효 예약 = 상태 예약 + 날짜 ≥ 오늘, 또는 진행중 (04 용어, 05 POL-81) */
    private static final String VALID_RESERVATION =
        "(r.status = 'IN_PROGRESS' OR (r.status = 'RESERVED' AND DATE(r.reserved_at) >= ?))";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private BriefingService briefingService;

    private JdbcTemplate jdbc;
    private LocalDate today;
    private long shopA;
    private String ownerA;

    @BeforeEach
    void applySeedAndLogin() throws Exception {
        jdbc = new JdbcTemplate(dataSource);
        Connection connection = DataSourceUtils.getConnection(dataSource);
        ScriptUtils.executeSqlScript(connection, new EncodedResource(SEED, StandardCharsets.UTF_8));
        TestTermsAgreement.agreeAllOwners(jdbc);
        TestShopProfile.completeAll(jdbc);
        today = LocalDate.now(ClockConfig.SEOUL);
        assertThat(LocalDate.parse(jdbc.queryForObject("SELECT DATE_FORMAT(@today, '%Y-%m-%d')", String.class)))
            .as("시드의 오늘(@today)과 앱의 오늘(Asia/Seoul)").isEqualTo(today);
        shopA = jdbc.queryForObject("SELECT id FROM shop WHERE name = '차곡카센터'", Long.class);
        ownerA = login("owner_a");
    }

    private long customerId(String name) {
        return jdbc.queryForObject("SELECT id FROM customer WHERE shop_id = ? AND name = ?", Long.class, shopA, name);
    }

    private long staffId(String loginId) {
        return jdbc.queryForObject("SELECT id FROM staff WHERE login_id = ?", Long.class, loginId);
    }

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    private String login(String loginId) throws Exception {
        String body = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"loginId\":\"" + loginId + "\",\"password\":\"1234\"}"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return "Bearer " + JsonPath.<String>read(body, "$.data.accessToken");
    }

    private String body(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("Authorization", ownerA))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    // ------------------------------------------------------------------ 정비사 · 퇴사자

    @Test
    @DisplayName("정비사: A 정비소 계정 5개(사장 1·활성 정비사 3·퇴사 1). 퇴사자 mech_old는 비활성이고 담당 유효 예약이 없으며 과거 예약·기록만 남는다")
    void staffAndRetiredMechanic() {
        assertThat(jdbc.queryForList("SELECT CONCAT(login_id, ':', role, ':', active) FROM staff WHERE shop_id = ? ORDER BY id",
            String.class, shopA))
            .containsExactly("owner_a:OWNER:1", "mech_a:MECHANIC:1", "mech_a2:MECHANIC:1", "mech_a3:MECHANIC:1", "mech_old:MECHANIC:0");

        long retired = staffId("mech_old");
        // 비활성화(50)는 담당 유효 예약이 없을 때만 되므로 퇴사자에게 유효 예약이 있으면 모순이다
        assertThat(count("SELECT COUNT(*) FROM reservation r WHERE r.assignee_staff_id = ? AND " + VALID_RESERVATION,
            retired, today)).isZero();
        assertThat(count("SELECT COUNT(*) FROM reservation WHERE assignee_staff_id = ? AND status = 'COMPLETED'", retired))
            .isGreaterThanOrEqualTo(5);
        assertThat(count("SELECT COUNT(*) FROM maintenance_record WHERE staff_id = ?", retired)).isGreaterThanOrEqualTo(8);
        // 퇴사자는 지난 날짜의 예약·기록만 갖는다
        assertThat(count("SELECT COUNT(*) FROM reservation WHERE assignee_staff_id = ? AND DATE(reserved_at) >= ?", retired, today)).isZero();
        assertThat(count("SELECT COUNT(*) FROM maintenance_record WHERE staff_id = ? AND record_date >= ?", retired, today)).isZero();

        // 앞으로 예약은 활성 정비사에게: mech_a2가 가장 많이 맡아 비활성화가 막힌다
        long a2 = staffId("mech_a2");
        assertThat(count("SELECT COUNT(*) FROM reservation r WHERE r.assignee_staff_id = ? AND " + VALID_RESERVATION, a2, today))
            .isGreaterThanOrEqualTo(5);
        for (String mechanic : List.of("mech_a", "mech_a3")) {
            assertThat(count("SELECT COUNT(*) FROM reservation r WHERE r.assignee_staff_id = ? AND " + VALID_RESERVATION,
                staffId(mechanic), today)).as(mechanic).isPositive();
        }
    }

    @Test
    @DisplayName("퇴사자 mech_old 로그인은 403 ACCOUNT_INACTIVE, 활성 정비사 mech_a2·mech_a3는 로그인되고 담당 후보(36)에는 퇴사자만 빠진다")
    void retiredMechanicCannotLogIn() throws Exception {
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"loginId\":\"mech_old\",\"password\":\"1234\"}"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error.code").value("ACCOUNT_INACTIVE"));
        login("mech_a2");
        login("mech_a3");

        String assignees = body(get("/api/staff/assignees"));
        List<String> names = JsonPath.read(assignees, "$.data.items[*].name");
        assertThat(names).containsExactly("박사장", "김정비", "이정비", "정정비");
        // 퇴사자가 처리한 과거 기록의 담당 이름은 남는다(담당 후보에서만 빠짐, colorIndex는 비활성 포함 순번)
        assertThat(jdbc.queryForObject("SELECT name FROM staff WHERE login_id = 'mech_old'", String.class)).isEqualTo("이퇴사");
    }

    @Test
    @DisplayName("활성 정비사 mech_a2는 앞으로 예약이 있어 비활성화(50)가 409 HAS_ACTIVE_RESERVATION, 이미 퇴사한 mech_old는 409 INVALID_STATUS_TRANSITION")
    void deactivateBlockedByFutureReservations() throws Exception {
        mvc.perform(post("/api/staff/" + staffId("mech_a2") + "/deactivate").header("Authorization", ownerA))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("HAS_ACTIVE_RESERVATION"));
        mvc.perform(post("/api/staff/" + staffId("mech_old") + "/deactivate").header("Authorization", ownerA))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("INVALID_STATUS_TRANSITION"));
    }

    // ------------------------------------------------------------------ 익명화된 고객

    @Test
    @DisplayName("이미 익명화된 고객 2명: 이름 (삭제된 고객)·연락처 빈 값·동의 해제·ANONYMIZED + anonymized_at, 차량 번호 익명-{id}, 이력·예약 보존, 연락 기록 memo 없음")
    void anonymizedCustomers() throws Exception {
        List<Long> ids = jdbc.queryForList(
            "SELECT id FROM customer WHERE shop_id = ? AND status = 'ANONYMIZED' ORDER BY id", Long.class, shopA);
        assertThat(ids).hasSize(2);
        for (long id : ids) {
            var row = jdbc.queryForMap("SELECT name, phone, consent, anonymized_at FROM customer WHERE id = ?", id);
            assertThat(row.get("name")).isEqualTo("(삭제된 고객)");
            assertThat(row.get("phone")).isEqualTo("");
            assertThat(jdbc.queryForObject("SELECT consent FROM customer WHERE id = ?", Boolean.class, id)).isFalse();
            assertThat(row.get("anonymized_at")).isNotNull();

            List<Long> vehicles = jdbc.queryForList("SELECT id FROM vehicle WHERE customer_id = ?", Long.class, id);
            assertThat(vehicles).hasSize(1);
            long vehicle = vehicles.get(0);
            var v = jdbc.queryForMap("SELECT plate_number, model, model_year, latest_mileage FROM vehicle WHERE id = ?", vehicle);
            assertThat(v.get("plate_number")).isEqualTo("익명-" + vehicle);
            assertThat(v.get("model")).isNotNull();
            assertThat(v.get("model_year")).isNotNull();
            assertThat(v.get("latest_mileage")).isNotNull();
            assertThat(count("SELECT COUNT(*) FROM maintenance_record WHERE vehicle_id = ?", vehicle)).isGreaterThanOrEqualTo(2);
            assertThat(count("SELECT COUNT(*) FROM reservation WHERE vehicle_id = ?", vehicle)).isEqualTo(1);
            assertThat(count("SELECT COUNT(*) FROM reservation r WHERE r.vehicle_id = ? AND " + VALID_RESERVATION, vehicle, today)).isZero();
            assertThat(count("SELECT COUNT(*) FROM contact_log WHERE customer_id = ?", id)).isEqualTo(1);
            assertThat(count("SELECT COUNT(*) FROM contact_log WHERE customer_id = ? AND memo IS NOT NULL", id)).isZero();
        }
        // 익명화는 되돌릴 수 없어 다시 익명화하면 409 (49)
        mvc.perform(post("/api/customers/" + ids.get(0) + "/anonymize").header("Authorization", ownerA))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("INVALID_STATUS_TRANSITION"));
        // 05 목록에는 나오지 않는다
        List<String> names = JsonPath.read(body(get("/api/customers").param("size", "50")), "$.data.items[*].name");
        assertThat(names).doesNotContain("(삭제된 고객)");
    }

    // ------------------------------------------------------------------ 보관 기간 경과 고객 (48·49)

    @Test
    @DisplayName("48: 경과 고객 3명(도예시 5년 4개월·고예시 방문 없음 5년 3개월·남예시 5년 2개월)이 기준일 순으로 나오고, 경계(엄직전)·비활성(구휴면)·익명화 고객은 나오지 않는다")
    void retentionDueList() throws Exception {
        String list = body(get("/api/customers/retention-due").param("size", "50"));
        assertThat(JsonPath.<Integer>read(list, "$.data.totalElements")).isEqualTo(3);
        assertThat(JsonPath.<List<String>>read(list, "$.data.items[*].name")).containsExactly("도예시", "고예시", "남예시");
        // 도예시: 마지막 방문 D-64개월
        assertThat(JsonPath.<String>read(list, "$.data.items[0].lastVisitDate")).isEqualTo(today.minusMonths(64).toString());
        assertThat(JsonPath.<String>read(list, "$.data.items[0].baseDate")).isEqualTo(today.minusMonths(64).toString());
        // 고예시: 방문이 없어 기준일 = 등록일(D-63개월), 차량 1대
        assertThat(JsonPath.<Object>read(list, "$.data.items[1].lastVisitDate")).isNull();
        assertThat(JsonPath.<String>read(list, "$.data.items[1].baseDate")).isEqualTo(today.minusMonths(63).toString());
        assertThat(JsonPath.<Integer>read(list, "$.data.items[1].vehicles.length()")).isEqualTo(1);
        // 남예시: 마지막 방문 D-62개월
        assertThat(JsonPath.<String>read(list, "$.data.items[2].lastVisitDate")).isEqualTo(today.minusMonths(62).toString());
    }

    @Test
    @DisplayName("49: 남예시·고예시는 익명화 성공(차량 번호 익명-{id}), 도예시는 앞으로 예약이 있어 409 HAS_ACTIVE_RESERVATION, 엄직전은 5년 전이라 409 RETENTION_NOT_REACHED")
    void anonymizeScenarios() throws Exception {
        long withReservation = customerId("도예시");
        long notReached = customerId("엄직전");
        long noVisit = customerId("고예시");
        long oldVisit = customerId("남예시");

        mvc.perform(post("/api/customers/" + withReservation + "/anonymize").header("Authorization", ownerA))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("HAS_ACTIVE_RESERVATION"));
        mvc.perform(post("/api/customers/" + notReached + "/anonymize").header("Authorization", ownerA))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("RETENTION_NOT_REACHED"));

        for (long customer : new long[] {noVisit, oldVisit}) {
            mvc.perform(post("/api/customers/" + customer + "/anonymize").header("Authorization", ownerA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.customerId").value(customer));
            long vehicle = jdbc.queryForObject("SELECT id FROM vehicle WHERE customer_id = ?", Long.class, customer);
            assertThat(jdbc.queryForObject("SELECT plate_number FROM vehicle WHERE id = ?", String.class, vehicle))
                .isEqualTo("익명-" + vehicle);
            assertThat(jdbc.queryForObject("SELECT name FROM customer WHERE id = ?", String.class, customer)).isEqualTo("(삭제된 고객)");
        }
        // 실행한 두 명은 목록에서 빠지고 막힌 도예시만 남는다
        String list = body(get("/api/customers/retention-due").param("size", "50"));
        assertThat(JsonPath.<List<String>>read(list, "$.data.items[*].name")).containsExactly("도예시");
    }

    // ------------------------------------------------------------------ 고객·예약 전체 모양

    @Test
    @DisplayName("보강 데이터 모양: 비활성 고객 1명, 경과·경계·비활성 고객은 동의 N, 차량마다 유효 예약 1건 이하, 완료 예약은 같은 날 정비 기록이 있고, 오늘 예약은 3건 그대로")
    void bulkShape() {
        assertThat(count("SELECT COUNT(*) FROM customer WHERE shop_id = ? AND status = 'INACTIVE'", shopA)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM customer WHERE name = '구휴면'", String.class)).isEqualTo("INACTIVE");
        assertThat(count("SELECT COUNT(*) FROM customer WHERE shop_id = ? AND consent AND name IN ('고예시','남예시','도예시','엄직전','구휴면')",
            shopA)).isZero();

        assertThat(count("SELECT COUNT(*) FROM (SELECT r.vehicle_id FROM reservation r WHERE " + VALID_RESERVATION
            + " GROUP BY r.vehicle_id HAVING COUNT(*) > 1) t", today)).as("차량마다 유효 예약 1건 이하(POL-91)").isZero();
        // 같은 담당·같은 시각의 유효 예약 없음 (POL-92)
        assertThat(count("SELECT COUNT(*) FROM (SELECT r.assignee_staff_id, r.reserved_at FROM reservation r WHERE " + VALID_RESERVATION
            + " GROUP BY r.assignee_staff_id, r.reserved_at HAVING COUNT(*) > 1) t", today)).isZero();
        // 비활성·익명화 고객의 차량에는 유효 예약이 없다
        assertThat(count("SELECT COUNT(*) FROM reservation r JOIN vehicle v ON v.id = r.vehicle_id JOIN customer c ON c.id = v.customer_id"
            + " WHERE c.status <> 'ACTIVE' AND " + VALID_RESERVATION, today)).isZero();

        assertThat(count("SELECT COUNT(*) FROM reservation WHERE status = 'COMPLETED'")).isEqualTo(13);
        assertThat(count("SELECT COUNT(*) FROM reservation WHERE status = 'CANCELED'")).isEqualTo(3);
        assertThat(count("SELECT COUNT(*) FROM reservation WHERE status = 'NO_SHOW'")).isEqualTo(3);
        // 완료 예약 = 같은 차량·같은 날 정비 기록(방문)이 있다
        assertThat(count("SELECT COUNT(*) FROM reservation r WHERE r.status = 'COMPLETED' AND NOT EXISTS ("
            + "SELECT 1 FROM maintenance_record m WHERE m.vehicle_id = r.vehicle_id AND m.record_date = DATE(r.reserved_at))")).isZero();
        // 앞으로 예약: 07 7.3의 34나0002(D+2) + 보강 13건, 오늘 예약은 7.5의 3건 그대로
        assertThat(count("SELECT COUNT(*) FROM reservation WHERE shop_id = ? AND status = 'RESERVED' AND DATE(reserved_at) > ?", shopA, today))
            .isEqualTo(14);
        assertThat(count("SELECT COUNT(*) FROM reservation WHERE shop_id = ? AND DATE(reserved_at) = ?", shopA, today)).isEqualTo(3);
        // 달력 채우기: 오늘을 뺀 지난 4주·앞으로 3주 안에만 (범위 밖 예약 없음)
        assertThat(count("SELECT COUNT(*) FROM reservation WHERE shop_id = ? AND (DATE(reserved_at) < ? OR DATE(reserved_at) > ?)",
            shopA, today.minusDays(28), today.plusDays(21))).isZero();
    }

    // ------------------------------------------------------------------ 노쇼 후 미예약 (#259, 이슈 댓글 eunjung01230 요구)

    @Test
    @DisplayName("노쇼 후 미예약: A 오늘 운영 브리핑에 66카0011(오세훈) 1대만 나오고 B 정비소에는 없다. 기존 노쇼 2건(뒤 예약·방문, 익명화)은 빠진다")
    void noShowNotFollowedHasOneVehicle() {
        BriefingResponse briefing = briefingService.getBriefing(shopA);
        BriefingResponse.Task task = briefing.tasks().stream().filter(t -> t.key().equals("NO_SHOW_NOT_FOLLOWED")).findFirst().orElseThrow();
        assertThat(task.count()).isEqualTo(1);
        assertThat(task.items()).singleElement().satisfies(item -> {
            assertThat(item.plateNumber()).isEqualTo("66카0011");
            assertThat(item.customerName()).isEqualTo("오세훈");
            assertThat(item.date()).isEqualTo(today.minusDays(6));
        });

        long shopB = jdbc.queryForObject("SELECT id FROM shop WHERE name = '바른카센터'", Long.class);
        BriefingResponse other = briefingService.getBriefing(shopB);
        assertThat(other.tasks().stream().filter(t -> t.key().equals("NO_SHOW_NOT_FOLLOWED")).findFirst().orElseThrow().count()).isZero();
    }

    // ------------------------------------------------------------------ 재고 (#259, 이슈 댓글 eunjung01230 요구)

    @Test
    @DisplayName("재고: A 부품 정상·부족·품절 각 1개 이상, 단위 EA·L 모두, part_no 중복 없음, 다른 정비소 부품 없음")
    void inventoryPartsCoverEveryStockStatusAndUnit() {
        assertThat(count("SELECT COUNT(*) FROM part WHERE shop_id = ?", shopA)).isEqualTo(8);
        assertThat(count("SELECT COUNT(*) FROM part WHERE shop_id <> ?", shopA)).as("A 밖 부품").isZero();
        // 재고 상태는 칼럼이 아니라 계산 (V8: 품절 = 0, 부족 = 0 < 현재고 ≤ 안전재고 and 안전재고 > 0, 나머지 정상)
        assertThat(count("SELECT COUNT(*) FROM part WHERE shop_id = ? AND current_quantity = 0", shopA)).isGreaterThanOrEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM part WHERE shop_id = ? AND safety_quantity > 0"
            + " AND current_quantity > 0 AND current_quantity <= safety_quantity", shopA)).isGreaterThanOrEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM part WHERE shop_id = ? AND current_quantity > 0 AND current_quantity > safety_quantity",
            shopA)).isGreaterThanOrEqualTo(1);
        assertThat(jdbc.queryForList("SELECT DISTINCT unit FROM part WHERE shop_id = ? ORDER BY unit", String.class, shopA))
            .containsExactly("EA", "L");
        assertThat(count("SELECT COUNT(*) FROM (SELECT LOWER(part_no) FROM part WHERE shop_id = ? GROUP BY LOWER(part_no) HAVING COUNT(*) > 1) d",
            shopA)).isZero();
        // EA는 정수만 (V8: 단위별 검사는 서버, 시드도 지킨다)
        assertThat(count("SELECT COUNT(*) FROM part WHERE unit = 'EA' AND (current_quantity <> FLOOR(current_quantity)"
            + " OR safety_quantity <> FLOOR(safety_quantity))")).isZero();
        assertThat(count("SELECT COUNT(*) FROM part WHERE active = FALSE OR version <> 0")).isZero();
    }

    @Test
    @DisplayName("재고: 부품마다 INITIAL 1행, 모든 이동 after = before + delta·0 이상, 이어서 쌓여 마지막 after = 현재고, 정비 사용 이동은 방문 차량·방문 키와 같다")
    void stockMovementsAreConsistentWithCurrentQuantity() {
        assertThat(count("SELECT COUNT(*) FROM part p WHERE p.shop_id = ? AND (SELECT COUNT(*) FROM stock_movement m"
            + " WHERE m.part_id = p.id AND m.type = 'INITIAL') <> 1", shopA)).isZero();
        assertThat(count("SELECT COUNT(*) FROM stock_movement WHERE after_quantity <> before_quantity + delta"
            + " OR before_quantity < 0 OR after_quantity < 0")).isZero();
        assertThat(count("SELECT COUNT(*) FROM stock_movement WHERE shop_id <> ?", shopA)).isZero();
        // 부품별로 시각 순서(같은 시각은 id)대로 이어진다: 다음 before = 앞 after, 첫 before = 0(INITIAL), 마지막 after = 현재고
        for (Long partId : jdbc.queryForList("SELECT id FROM part WHERE shop_id = ?", Long.class, shopA)) {
            List<Map<String, Object>> moves = jdbc.queryForList(
                "SELECT type, before_quantity, after_quantity FROM stock_movement WHERE part_id = ? ORDER BY created_at, id", partId);
            assertThat(moves.get(0).get("type")).as("첫 이동 of part %s", partId).isEqualTo("INITIAL");
            assertThat(((BigDecimal) moves.get(0).get("before_quantity")).signum()).isZero();
            for (int i = 1; i < moves.size(); i++) {
                assertThat((BigDecimal) moves.get(i).get("before_quantity")).as("part %s 이동 %s의 before", partId, i)
                    .isEqualByComparingTo((BigDecimal) moves.get(i - 1).get("after_quantity"));
            }
            BigDecimal last = (BigDecimal) moves.get(moves.size() - 1).get("after_quantity");
            BigDecimal current = jdbc.queryForObject("SELECT current_quantity FROM part WHERE id = ?", BigDecimal.class, partId);
            assertThat(last).as("마지막 after = 현재고 of part %s", partId).isEqualByComparingTo(current);
        }
        // 정비 사용 이동: delta 음수, 차량·방문 키가 있고 그 방문의 정비 기록과 같은 차량. 그 외 이동은 차량·방문 키가 없다
        assertThat(count("SELECT COUNT(*) FROM stock_movement WHERE type = 'MAINTENANCE_OUT'")).isEqualTo(6);
        assertThat(count("SELECT COUNT(*) FROM stock_movement WHERE type = 'MAINTENANCE_OUT' AND (delta >= 0"
            + " OR vehicle_id IS NULL OR visit_key IS NULL)")).isZero();
        assertThat(count("SELECT COUNT(*) FROM stock_movement WHERE type <> 'MAINTENANCE_OUT' AND (vehicle_id IS NOT NULL OR visit_key IS NOT NULL)"))
            .isZero();
        assertThat(count("SELECT COUNT(*) FROM stock_movement m WHERE m.type = 'MAINTENANCE_OUT' AND NOT EXISTS ("
            + "SELECT 1 FROM maintenance_record r WHERE r.shop_id = m.shop_id AND r.visit_key = m.visit_key AND r.vehicle_id = m.vehicle_id)"))
            .isZero();
    }

    @Test
    @DisplayName("재고: 기존 A 방문 2~3개에 STOCK 줄과 EXTERNAL·CUSTOMER 줄 각 1개 이상, STOCK 수량 = MAINTENANCE_OUT 수량, (정비소·방문·부품) 중복 없음")
    void partUsageMatchesStockMovements() {
        assertThat(count("SELECT COUNT(DISTINCT visit_key) FROM maintenance_part_usage WHERE shop_id = ?", shopA)).isBetween(2, 3);
        assertThat(count("SELECT COUNT(*) FROM maintenance_part_usage WHERE shop_id <> ?", shopA)).isZero();
        assertThat(count("SELECT COUNT(*) FROM maintenance_part_usage WHERE source = 'STOCK'")).isGreaterThanOrEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM maintenance_part_usage WHERE source = 'EXTERNAL'")).isGreaterThanOrEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM maintenance_part_usage WHERE source = 'CUSTOMER'")).isGreaterThanOrEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM (SELECT 1 FROM maintenance_part_usage GROUP BY shop_id, visit_key, part_id HAVING COUNT(*) > 1) d"))
            .isZero();
        // 사용 줄은 실제 방문(정비 기록)의 같은 차량·같은 정비소에 붙는다
        assertThat(count("SELECT COUNT(*) FROM maintenance_part_usage u WHERE NOT EXISTS ("
            + "SELECT 1 FROM maintenance_record r WHERE r.shop_id = u.shop_id AND r.visit_key = u.visit_key AND r.vehicle_id = u.vehicle_id)"))
            .isZero();
        // STOCK 줄마다 같은 (방문·부품·차량)의 MAINTENANCE_OUT이 있고 수량이 같다. 반대로 MAINTENANCE_OUT마다 STOCK 줄이 있다
        assertThat(count("SELECT COUNT(*) FROM maintenance_part_usage u WHERE u.source = 'STOCK' AND NOT EXISTS ("
            + "SELECT 1 FROM stock_movement m WHERE m.type = 'MAINTENANCE_OUT' AND m.shop_id = u.shop_id AND m.visit_key = u.visit_key"
            + " AND m.part_id = u.part_id AND m.vehicle_id = u.vehicle_id AND -m.delta = u.quantity)")).isZero();
        assertThat(count("SELECT COUNT(*) FROM stock_movement m WHERE m.type = 'MAINTENANCE_OUT' AND NOT EXISTS ("
            + "SELECT 1 FROM maintenance_part_usage u WHERE u.source = 'STOCK' AND u.shop_id = m.shop_id AND u.visit_key = m.visit_key"
            + " AND u.part_id = m.part_id AND u.vehicle_id = m.vehicle_id AND u.quantity = -m.delta)")).isZero();
        // EXTERNAL·CUSTOMER는 재고를 움직이지 않는다 (그 방문·부품의 MAINTENANCE_OUT이 없다)
        assertThat(count("SELECT COUNT(*) FROM maintenance_part_usage u JOIN stock_movement m ON m.shop_id = u.shop_id"
            + " AND m.visit_key = u.visit_key AND m.part_id = u.part_id WHERE u.source <> 'STOCK'")).isZero();
    }
}
