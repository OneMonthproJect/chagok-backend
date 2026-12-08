package com.wanted.chagok.screen.visit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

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
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.test.web.servlet.MockMvc;

/**
 * P2-E5 공통 목록 규약(chagok-docs#335 · chagok-backend#236)을 실제 보안 필터·Controller·Service·MySQL로 본다: 05·48의 검색·정렬이
 * 쪽을 자르기 전 전체에 적용되는지(2쪽이 전체 기준), 값 없음 맨 뒤, 마지막 쪽 맞춤, totalAll, 잘못된 sort 400, 마스킹, 다른 정비소 섞임 없음,
 * 정비사의 48 403. 이 테스트가 만든 행은 {@code @AfterEach}에서 지운다.
 */
@Tag("db")
@SpringBootTest
@AutoConfigureMockMvc
class ListQueryDbTest {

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

    @BeforeEach
    void data() {
        shopA = insert("INSERT INTO shop (name, phone, created_at) VALUES (?, ?, ?)", "목록A" + suffix, "02-000-0001", LocalDateTime.now());
        shopB = insert("INSERT INTO shop (name, phone, created_at) VALUES (?, ?, ?)", "목록B" + suffix, "02-000-0002", LocalDateTime.now());
        owner = insertStaff(shopA, "lo_" + suffix, "OWNER");
        mechanic = insertStaff(shopA, "lm_" + suffix, "MECHANIC");
        ownerB = insertStaff(shopB, "lb_" + suffix, "OWNER");
        TestTermsAgreement.agreeShop(jdbc, shopA);
        TestShopProfile.complete(jdbc, shopA);
        TestTermsAgreement.agreeShop(jdbc, shopB);
        TestShopProfile.complete(jdbc, shopB);
        itemA = insert("INSERT INTO service_item (shop_id, code, name, cycle_months, cycle_km, active, sort_order, created_at) "
            + "VALUES (?, 'OIL', '엔진오일', 6, 10000, TRUE, 1, NOW())", shopA);
    }

    @AfterEach
    void cleanUp() {
        for (long shop : new long[] {shopA, shopB}) {
            jdbc.update("DELETE FROM maintenance_record WHERE shop_id = ?", shop);
            jdbc.update("DELETE FROM vehicle WHERE shop_id = ?", shop);
            jdbc.update("DELETE FROM customer WHERE shop_id = ?", shop);
            jdbc.update("DELETE FROM service_item WHERE shop_id = ?", shop);
            jdbc.update("DELETE FROM terms_agreement WHERE shop_id = ?", shop);
            jdbc.update("DELETE FROM staff WHERE shop_id = ?", shop);
            jdbc.update("DELETE FROM shop WHERE id = ?", shop);
        }
    }

    @Test
    @DisplayName("05 최근 방문순: 2쪽도 전체 기준, 같은 날은 id 내림차순, 방문 없음 맨 뒤, 연락처 마스킹, B 고객 섞임 없음")
    void customerSortAcrossPages() throws Exception {
        long c1 = customerWithVisit(shopA, "가" + suffix, "010-1000-0001", today.minusDays(30));
        long c2 = customerWithVisit(shopA, "나" + suffix, "010-1000-0002", null);
        long c3 = customerWithVisit(shopA, "다" + suffix, "010-1000-0003", today.minusDays(5));
        long c4 = customerWithVisit(shopA, "라" + suffix, "010-1000-0004", today.minusDays(30));
        customerWithVisit(shopB, "가" + suffix, "010-2000-0001", today.minusDays(1));

        String first = body("/api/customers?sort=lastVisitDate&size=2&page=0", token(mechanic, shopA, "MECHANIC"));
        String second = body("/api/customers?sort=lastVisitDate&size=2&page=1", token(mechanic, shopA, "MECHANIC"));

        assertThat(ids(first)).containsExactly(c3, c4);
        assertThat(ids(second)).containsExactly(c1, c2);
        assertThat(JsonPath.<Integer>read(first, "$.data.totalElements")).isEqualTo(4);
        assertThat(JsonPath.<Integer>read(first, "$.data.totalAll")).isEqualTo(4);
        assertThat(JsonPath.<String>read(first, "$.data.items[0].phone")).isEqualTo("010-****-0003");

        // 검색 + 이름 내림차순 + 범위 밖 쪽 → 마지막 쪽, totalAll은 검색 없는 전체
        String searched = body("/api/customers?q=" + suffix + "&sort=name,desc&size=3&page=9", token(owner, shopA, "OWNER"));
        assertThat(JsonPath.<Integer>read(searched, "$.data.page")).isEqualTo(1);
        assertThat(ids(searched)).containsExactly(c1);
        assertThat(JsonPath.<Integer>read(searched, "$.data.totalAll")).isEqualTo(4);
    }

    @Test
    @DisplayName("05 등록순은 DB 쪽 나누기: asc·desc, 범위 밖 쪽은 마지막 쪽")
    void customerCreatedAt() throws Exception {
        long c1 = customerWithVisit(shopA, "가" + suffix, "010-1000-0001", null);
        long c2 = customerWithVisit(shopA, "나" + suffix, "010-1000-0002", null);
        long c3 = customerWithVisit(shopA, "다" + suffix, "010-1000-0003", null);

        assertThat(ids(body("/api/customers?sort=createdAt,asc", token(owner, shopA, "OWNER")))).containsExactly(c1, c2, c3);
        assertThat(ids(body("/api/customers", token(owner, shopA, "OWNER")))).containsExactly(c3, c2, c1);
        String beyond = body("/api/customers?size=2&page=5", token(owner, shopA, "OWNER"));
        assertThat(JsonPath.<Integer>read(beyond, "$.data.page")).isEqualTo(1);
        assertThat(ids(beyond)).containsExactly(c1);
    }

    @Test
    @DisplayName("잘못된 sort는 05·48 모두 400 INVALID_INPUT(field sort)")
    void badSort() throws Exception {
        for (String url : List.of("/api/customers?sort=phone", "/api/customers?sort=name,up",
            "/api/customers/retention-due?sort=visitCount", "/api/customers/retention-due?sort=baseDate,x")) {
            var response = mvc.perform(get(url).header("Authorization", token(owner, shopA, "OWNER"))).andReturn().getResponse();
            String body = response.getContentAsString(StandardCharsets.UTF_8);
            assertThat(response.getStatus()).as(url).isEqualTo(400);
            assertThat(JsonPath.<String>read(body, "$.error.code")).isEqualTo("INVALID_INPUT");
            assertThat(JsonPath.<String>read(body, "$.error.fieldErrors[0].field")).isEqualTo("sort");
        }
    }

    @Test
    @DisplayName("48 q·sort·criteria·totalAll: 이름·연락처 검색, 최근 방문순, 응답에 연락처 없음, 정비사 403, B 고객 섞임 없음")
    void retentionSearchAndSort() throws Exception {
        long old = customer(shopA, "오래" + suffix, "010-3000-0001", today.minusYears(9));
        long visited = customer(shopA, "방문" + suffix, "010-3000-0002", today.minusYears(9));
        record(newVehicle(shopA, visited), today.minusYears(6));
        customer(shopA, "최근" + suffix, "010-3000-0003", today.minusYears(1)); // 미경과
        customer(shopB, "오래" + suffix, "010-3000-0001", today.minusYears(9));

        String all = body("/api/customers/retention-due?sort=lastVisitDate", token(owner, shopA, "OWNER"));
        assertThat(ids(all)).containsExactly(visited, old);
        assertThat(JsonPath.<Integer>read(all, "$.data.totalAll")).isEqualTo(2);
        assertThat(JsonPath.<Integer>read(all, "$.data.criteria.retentionYears")).isEqualTo(5);
        assertThat(JsonPath.<String>read(all, "$.data.criteria.basis")).isEqualTo("LAST_VISIT_OR_REGISTERED");
        assertThat(all).doesNotContain("010-3000").doesNotContain("\"phone\"");

        String byPhone = body("/api/customers/retention-due?q=3000-0001", token(owner, shopA, "OWNER"));
        assertThat(ids(byPhone)).containsExactly(old);
        assertThat(JsonPath.<Integer>read(byPhone, "$.data.totalElements")).isEqualTo(1);
        assertThat(JsonPath.<Integer>read(byPhone, "$.data.totalAll")).isEqualTo(2);

        assertThat(ids(body("/api/customers/retention-due?q=" + "방문" + suffix, token(owner, shopA, "OWNER")))).containsExactly(visited);
        assertThat(mvc.perform(get("/api/customers/retention-due?q=a").header("Authorization", token(mechanic, shopA, "MECHANIC")))
            .andReturn().getResponse().getStatus()).isEqualTo(403);
        assertThat(ids(body("/api/customers/retention-due", token(ownerB, shopB, "OWNER")))).hasSize(1).doesNotContain(old, visited);
    }

    @Test
    @DisplayName("차량 목록(API 74, P2-E5): 최근 방문순 2쪽도 전체 기준, 고객 이름 검색, 비활성 차량·비활성 고객은 includeInactive일 때만(비활성 고객 차량은 customerStatus INACTIVE), 익명화 고객 차량은 없음, 마스킹, B 차량 섞임 없음")
    void vehicleList() throws Exception {
        long kim = customer(shopA, "김" + suffix, "010-4000-0001", today.minusYears(1));
        long v1 = newVehicle(shopA, kim);
        long v2 = newVehicle(shopA, kim);
        long lee = customer(shopA, "이" + suffix, "010-4000-0002", today.minusYears(1));
        long v3 = newVehicle(shopA, lee);
        record(v1, today.minusDays(30));
        record(v3, today.minusDays(3));
        long off = newVehicle(shopA, lee);
        jdbc.update("UPDATE vehicle SET active = FALSE WHERE id = ?", off);
        long gone = customer(shopA, "박" + suffix, "010-4000-0003", today.minusYears(1));
        long v5 = newVehicle(shopA, gone);
        jdbc.update("UPDATE customer SET status = 'INACTIVE' WHERE id = ?", gone);
        long other = newVehicle(shopB, customer(shopB, "김" + suffix, "010-4000-0001", today.minusYears(1)));
        long anonymized = customer(shopA, "익명" + suffix, "010-4000-0004", today.minusYears(1));
        long hidden = newVehicle(shopA, anonymized);
        jdbc.update("UPDATE customer SET status = 'ANONYMIZED', anonymized_at = NOW() WHERE id = ?", anonymized);

        String first = body("/api/vehicles?sort=lastVisitDate&size=2", token(mechanic, shopA, "MECHANIC"));
        String second = body("/api/vehicles?sort=lastVisitDate&size=2&page=1", token(mechanic, shopA, "MECHANIC"));
        assertThat(vehicleIds(first)).containsExactly(v3, v1);
        assertThat(vehicleIds(second)).containsExactly(v2);
        assertThat(JsonPath.<Integer>read(first, "$.data.totalAll")).isEqualTo(3);
        assertThat(JsonPath.<String>read(first, "$.data.items[0].phone")).isEqualTo("010-****-0002");
        assertThat(JsonPath.<Integer>read(first, "$.data.items[1].visitCount")).isEqualTo(1);
        assertThat(first + second).doesNotContain("010-4000");

        String byName = body("/api/vehicles?q=" + "김" + suffix, token(owner, shopA, "OWNER"));
        assertThat(vehicleIds(byName)).containsExactly(v2, v1);
        assertThat(JsonPath.<Integer>read(byName, "$.data.totalAll")).isEqualTo(3);

        String withInactive = body("/api/vehicles?includeInactive=true", token(owner, shopA, "OWNER"));
        // 익명화 고객의 차량은 includeInactive여도 나오지 않는다
        assertThat(vehicleIds(withInactive)).containsExactly(v5, off, v3, v2, v1).doesNotContain(other, hidden);
        // 비활성 고객의 차량: 차량 자신은 활성(active true)이고 고객 상태로 비활성을 알린다(04 F-CUS-10)
        assertThat(JsonPath.<Boolean>read(withInactive, "$.data.items[0].active")).isTrue();
        assertThat(JsonPath.<String>read(withInactive, "$.data.items[0].customerStatus")).isEqualTo("INACTIVE");
        assertThat(JsonPath.<String>read(withInactive, "$.data.items[1].customerStatus")).isEqualTo("ACTIVE");
        assertThat(JsonPath.<Boolean>read(withInactive, "$.data.items[1].active")).isFalse();
        assertThat(vehicleIds(body("/api/vehicles", token(ownerB, shopB, "OWNER")))).containsExactly(other);
    }

    // ------------------------------------------------------------------ helpers

    private static List<Long> vehicleIds(String body) {
        return JsonPath.<List<Number>>read(body, "$.data.items[*].vehicleId").stream().map(Number::longValue).toList();
    }

    private String body(String url, String token) throws Exception {
        var response = mvc.perform(get(url).header("Authorization", token)).andReturn().getResponse();
        String body = response.getContentAsString(StandardCharsets.UTF_8);
        assertThat(response.getStatus()).as(url + " " + body).isEqualTo(200);
        return body;
    }

    private static List<Long> ids(String body) {
        return JsonPath.<List<Number>>read(body, "$.data.items[*].customerId").stream().map(Number::longValue).toList();
    }

    private String token(long staffId, long shopId, String role) {
        return "Bearer " + TestJwts.sign(secret, TestJwts.staff(staffId, shopId, role, Instant.now().plusSeconds(3600)));
    }

    private long customerWithVisit(long shop, String name, String phone, LocalDate visit) {
        long id = customer(shop, name, phone, today.minusYears(1));
        long vehicle = newVehicle(shop, id);
        if (visit != null) {
            record(vehicle, visit, shop);
        }
        return id;
    }

    private long customer(long shop, String name, String phone, LocalDate registered) {
        LocalDateTime created = registered.atTime(9, 0);
        return insert("INSERT INTO customer (shop_id, name, phone, consent, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?)",
            shop, name, phone, true, created, created);
    }

    private long newVehicle(long shop, long customer) {
        return insert("INSERT INTO vehicle (shop_id, customer_id, plate_number, created_at, updated_at) VALUES (?, ?, ?, ?, ?)",
            shop, customer, "V" + customer + "-" + suffix, LocalDateTime.now(), LocalDateTime.now());
    }

    private void record(long vehicle, LocalDate date) {
        record(vehicle, date, shopA);
    }

    private void record(long vehicle, LocalDate date, long shop) {
        long item = shop == shopA ? itemA : insert("INSERT INTO service_item (shop_id, code, name, cycle_months, cycle_km, active, "
            + "sort_order, created_at) VALUES (?, ?, '엔진오일', 6, 10000, TRUE, 1, NOW())", shop, "O" + vehicle);
        long staff = shop == shopA ? owner : ownerB;
        jdbc.update("INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, "
            + "record_type, source, staff_id, created_at, updated_at) VALUES (?, ?, ?, ?, ?, 'REPLACE', 'SHOP', ?, NOW(), NOW())",
            shop, vehicle, item, UUID.randomUUID().toString(), date, staff);
    }

    private long insertStaff(long shop, String loginId, String role) {
        return insert("INSERT INTO staff (shop_id, login_id, password_hash, name, role, created_at) VALUES (?, ?, ?, ?, ?, ?)",
            shop, loginId, "x", loginId, role, LocalDateTime.now());
    }

    private long insert(String sql, Object... args) {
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
