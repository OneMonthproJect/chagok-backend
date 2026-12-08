package com.wanted.chagok.domain.shop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.wanted.chagok.domain.shop.api.ShopReader;
import com.wanted.chagok.domain.shop.api.ShopRef;
import com.wanted.chagok.domain.shop.entity.Shop;
import com.wanted.chagok.domain.shop.repository.ShopRepository;
import com.wanted.chagok.global.auth.TestShopProfile;
import com.wanted.chagok.global.auth.TestTermsAgreement;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/**
 * API 31·33·34(08 8.1)·53·54(chagok-docs#301)를 실제 보안 필터·MySQL로 이어서 본다 (F-ADM-01·02, X18, 04 L15). 서비스 관리자만 부를 수 있고(사장·정비사 403),
 * 정지하면 새 로그인과 이미 받은 토큰의 요청이 모두 403 {@code SHOP_SUSPENDED}이고, 재개하면 같은 토큰과 새 로그인이 다시 통한다. 앱 전체가 뜨므로 MySQL이
 * 필요하다({@code ./gradlew dbTest}). 정비소·계정은 이 테스트가 직접 넣고(시드 의존 없음) 트랜잭션이 롤백한다.
 */
@Tag("db")
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ShopAdminDbTest {

    private static final String TEMP = "Temp#1234";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PasswordEncoder encoder;

    @Autowired
    private ShopReader shopReader;

    @Autowired
    private ShopRepository shopRepository;

    @jakarta.persistence.PersistenceContext
    private jakarta.persistence.EntityManager em;

    private final String suffix = UUID.randomUUID().toString().substring(0, 8);
    private long shopA;
    private long shopB;
    private String ownerALogin;
    private String mechanicALogin;
    private String ownerBLogin;

    @BeforeEach
    void data() {
        shopA = insertShop("A정비소" + suffix);
        shopB = insertShop("B정비소" + suffix);
        ownerALogin = "own_" + suffix;
        mechanicALogin = "mec_" + suffix;
        ownerBLogin = "ownb_" + suffix;
        insertStaff(shopA, ownerALogin, "OWNER");
        insertStaff(shopA, mechanicALogin, "MECHANIC");
        insertStaff(shopB, ownerBLogin, "OWNER");
        // 시드 사장 외에 이 테스트가 넣은 사장도 약관 확인에 걸리지 않게 한다(정비소 API를 부르는 흐름이 있어서)
        TestTermsAgreement.agreeAllOwners(jdbc);
        TestShopProfile.completeAll(jdbc);
    }

    @Test
    @DisplayName("31: 정지한 정비소도 목록에 나오고 shopId 오름차순, 연락처·계정 값은 싣지 않는다")
    void listIncludesSuspendedInIdOrder() throws Exception {
        jdbc.update("UPDATE shop SET status = 'SUSPENDED' WHERE id = ?", shopB);

        String body = mvc.perform(get("/api/admin/shops").header("Authorization", adminToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        List<Integer> ids = JsonPath.read(body, "$.data[*].shopId");
        assertThat(ids).isSorted().contains((int) shopA, (int) shopB);
        // 필터 경로는 일치한 줄의 목록을 돌려준다
        assertThat(JsonPath.<List<String>>read(body, "$.data[?(@.shopId==" + shopA + ")].status")).containsExactly("ACTIVE");
        assertThat(JsonPath.<List<String>>read(body, "$.data[?(@.shopId==" + shopB + ")].status")).containsExactly("SUSPENDED");
        assertThat(JsonPath.<List<String>>read(body, "$.data[?(@.shopId==" + shopA + ")].createdAt")).hasSize(1).doesNotContainNull();
        assertThat(body).doesNotContain("phone").doesNotContain("loginId");
    }

    @Test
    @DisplayName("33·34: 정지하면 새 로그인과 이미 받은 토큰이 403 SHOP_SUSPENDED, 재개하면 다시 통한다 (L15)")
    void suspendBlocksNewLoginResumeRestores() throws Exception {
        String admin = adminToken();
        String ownerToken = login(ownerALogin);

        mvc.perform(post("/api/admin/shops/" + shopA + "/suspend").header("Authorization", admin))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.shopId").value(shopA))
            .andExpect(jsonPath("$.data.status").value("SUSPENDED"));
        em.flush(); // MockMvc 요청은 테스트 트랜잭션에 합류하므로, JDBC로 읽기 전에 변경을 DB에 내보낸다
        assertThat(jdbc.queryForObject("SELECT status FROM shop WHERE id = ?", String.class, shopA)).isEqualTo("SUSPENDED");

        // 새 로그인은 막힌다 (사장·정비사 모두)
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"loginId\":\"" + ownerALogin + "\",\"password\":\"" + TEMP + "\"}"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error.code").value("SHOP_SUSPENDED"));
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"loginId\":\"" + mechanicALogin + "\",\"password\":\"" + TEMP + "\"}"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error.code").value("SHOP_SUSPENDED"));
        // 이미 받은 토큰도 요청마다 막힌다 (POL-15, D-97 S6). 03도 허용하지 않는다
        mvc.perform(get("/api/me").header("Authorization", ownerToken))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error.code").value("SHOP_SUSPENDED"));
        // 데이터·계정은 그대로
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM staff WHERE shop_id = ?", Long.class, shopA)).isEqualTo(2L);

        mvc.perform(post("/api/admin/shops/" + shopA + "/resume").header("Authorization", admin))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status").value("ACTIVE"));
        em.flush();
        assertThat(jdbc.queryForObject("SELECT status FROM shop WHERE id = ?", String.class, shopA)).isEqualTo("ACTIVE");
        login(ownerALogin);
        // 재개하면 정지 전에 받은 토큰이 같은 토큰으로 다시 통한다 (토큰을 폐기하지 않음)
        mvc.perform(get("/api/me").header("Authorization", ownerToken)).andExpect(status().isOk());
    }

    @Test
    @DisplayName("33·34 + S6: 정지 전에 받은 사장·정비사 토큰은 03과 대표 API에서 403 SHOP_SUSPENDED, 재개하면 같은 토큰 200, B 정비소·관리자는 영향 없다")
    void suspendedShopBlocksIssuedTokensOnly() throws Exception {
        String admin = adminToken();
        String ownerA = login(ownerALogin);
        String mechanicA = login(mechanicALogin);
        String ownerB = login(ownerBLogin);

        mvc.perform(post("/api/admin/shops/" + shopA + "/suspend").header("Authorization", admin)).andExpect(status().isOk());
        em.flush();

        for (String token : List.of(ownerA, mechanicA)) {
            for (String path : List.of("/api/me", "/api/staff", "/api/staff/assignees", "/api/vehicles/1")) {
                mvc.perform(get(path).header("Authorization", token))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error.code").value("SHOP_SUSPENDED"));
            }
        }
        // 격리: B 정비소 토큰·관리자 토큰은 영향 없다
        mvc.perform(get("/api/me").header("Authorization", ownerB)).andExpect(status().isOk());
        mvc.perform(get("/api/staff/assignees").header("Authorization", ownerB)).andExpect(status().isOk());
        mvc.perform(get("/api/admin/shops").header("Authorization", admin)).andExpect(status().isOk());

        mvc.perform(post("/api/admin/shops/" + shopA + "/resume").header("Authorization", admin)).andExpect(status().isOk());
        em.flush();
        for (String token : List.of(ownerA, mechanicA)) {
            mvc.perform(get("/api/me").header("Authorization", token)).andExpect(status().isOk());
            mvc.perform(get("/api/staff/assignees").header("Authorization", token)).andExpect(status().isOk());
        }
    }

    @Test
    @DisplayName("S6 순서: 정지 정비소의 비활성 정비사는 기존 토큰도 새 로그인도 SHOP_SUSPENDED, 정지가 풀리면 ACCOUNT_INACTIVE (계약 ⓐ)")
    void suspendedShopComesBeforeInactiveAccount() throws Exception {
        String admin = adminToken();
        String mechanicToken = login(mechanicALogin);
        jdbc.update("UPDATE staff SET active = FALSE WHERE login_id = ?", mechanicALogin);
        em.flush();
        em.clear(); // 로그인 때 읽은 Staff(active=true)가 영속성 컨텍스트에 남아 있으면 필터가 낡은 값을 본다(MockMvc가 테스트 트랜잭션에 합류)
        mvc.perform(get("/api/me").header("Authorization", mechanicToken))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error.code").value("ACCOUNT_INACTIVE"));

        mvc.perform(post("/api/admin/shops/" + shopA + "/suspend").header("Authorization", admin)).andExpect(status().isOk());
        em.flush();
        mvc.perform(get("/api/me").header("Authorization", mechanicToken))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error.code").value("SHOP_SUSPENDED"));
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"loginId\":\"" + mechanicALogin + "\",\"password\":\"" + TEMP + "\"}"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error.code").value("SHOP_SUSPENDED"));

        mvc.perform(post("/api/admin/shops/" + shopA + "/resume").header("Authorization", admin)).andExpect(status().isOk());
        em.flush();
        mvc.perform(get("/api/me").header("Authorization", mechanicToken))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error.code").value("ACCOUNT_INACTIVE"));
    }

    @Test
    @DisplayName("33·34: 이미 그 상태면 409 INVALID_STATUS_TRANSITION, 없는 정비소 404, 경로 id 형식 오류 400, 상태는 그대로")
    void repeatMissingAndMalformed() throws Exception {
        String admin = adminToken();

        mvc.perform(post("/api/admin/shops/" + shopA + "/resume").header("Authorization", admin))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("INVALID_STATUS_TRANSITION"));
        mvc.perform(post("/api/admin/shops/" + shopA + "/suspend").header("Authorization", admin)).andExpect(status().isOk());
        mvc.perform(post("/api/admin/shops/" + shopA + "/suspend").header("Authorization", admin))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("INVALID_STATUS_TRANSITION"));
        em.flush();
        assertThat(jdbc.queryForObject("SELECT status FROM shop WHERE id = ?", String.class, shopA)).isEqualTo("SUSPENDED");

        mvc.perform(post("/api/admin/shops/999999999/suspend").header("Authorization", admin))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        mvc.perform(post("/api/admin/shops/abc/suspend").header("Authorization", admin))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"));
    }

    @Test
    @DisplayName("33: 다른 정비소는 영향 없다 — A를 정지해도 B 사장은 로그인된다")
    void suspendOnlyAffectsThatShop() throws Exception {
        mvc.perform(post("/api/admin/shops/" + shopA + "/suspend").header("Authorization", adminToken())).andExpect(status().isOk());

        login(ownerBLogin);
        assertThat(jdbc.queryForObject("SELECT status FROM shop WHERE id = ?", String.class, shopB)).isEqualTo("ACTIVE");
    }

    @Test
    @DisplayName("X18: 사장·정비사 토큰으로 31·33·34 → 403 FORBIDDEN, 상태는 그대로, 토큰 없음 401")
    void ownerAndMechanicTokensAreForbidden() throws Exception {
        for (String token : List.of(login(ownerALogin), login(mechanicALogin))) {
            mvc.perform(get("/api/admin/shops").header("Authorization", token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
            mvc.perform(post("/api/admin/shops/" + shopB + "/suspend").header("Authorization", token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
            mvc.perform(post("/api/admin/shops/" + shopB + "/resume").header("Authorization", token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
        }
        assertThat(jdbc.queryForObject("SELECT status FROM shop WHERE id = ?", String.class, shopB)).isEqualTo("ACTIVE");

        mvc.perform(get("/api/admin/shops")).andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.error.code").value("AUTH_REQUIRED"));
        mvc.perform(post("/api/admin/shops/" + shopB + "/suspend")).andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.error.code").value("AUTH_REQUIRED"));
    }

    @Test
    @DisplayName("53·54: V2 이전 정비소(빈 brn·주소)를 불러와 고치면 네 칸만 저장 — 정지 상태·생성일·개설 관리자·계정·고객·차량·다른 정비소는 그대로")
    void legacySuspendedShopInfoUpdate() throws Exception {
        String admin = adminToken();
        String brn = TestBrns.unique();
        long customer = insertCustomer(shopA);
        long vehicle = insertVehicle(shopA, customer);
        jdbc.update("UPDATE shop SET status = 'SUSPENDED' WHERE id = ?", shopA);
        Map<String, Object> before = jdbc.queryForMap("SELECT status, created_at, created_by_admin_id FROM shop WHERE id = ?", shopA);

        mvc.perform(get("/api/admin/shops/" + shopA).header("Authorization", admin))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.shopId").value(shopA))
            .andExpect(jsonPath("$.data.name").value("A정비소" + suffix))
            .andExpect(jsonPath("$.data.phone").value("02-000-0000"))
            .andExpect(jsonPath("$.data.brn").value(""))
            .andExpect(jsonPath("$.data.shopAddress").value(""))
            .andExpect(jsonPath("$.data.status").doesNotExist());

        // 네 칸 밖의 필드(id·상태·생성일·계정)는 보내도 무시한다
        mvc.perform(patch("/api/admin/shops/" + shopA).header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                .content("{ \"name\": \" 새이름" + suffix + " \", \"phone\": \"02-1234-5678\", \"brn\": \"" + TestBrns.hyphenated(brn) + "\","
                    + " \"shopAddress\": \"서울시 새길구 새길로 2\", \"version\": 0, \"shopId\": " + shopB + ", \"status\": \"ACTIVE\","
                    + " \"createdAt\": \"2020-01-01T00:00:00\", \"createdByAdminId\": 1, \"owner\": { \"loginId\": \"hijack01\" } }"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.shopId").value(shopA))
            .andExpect(jsonPath("$.data.name").value("새이름" + suffix))
            .andExpect(jsonPath("$.data.brn").value(brn))
            .andExpect(jsonPath("$.data.shopAddress").value("서울시 새길구 새길로 2"))
            .andExpect(jsonPath("$.data.version").value(1));
        em.flush();

        Map<String, Object> after = jdbc.queryForMap(
            "SELECT name, phone, brn, shop_address, status, created_at, created_by_admin_id FROM shop WHERE id = ?", shopA);
        assertThat(after.get("name")).isEqualTo("새이름" + suffix);
        assertThat(after.get("phone")).isEqualTo("02-1234-5678");
        assertThat(after.get("brn")).isEqualTo(brn);
        assertThat(after.get("shop_address")).isEqualTo("서울시 새길구 새길로 2");
        assertThat(after.get("status")).isEqualTo(before.get("status")).isEqualTo("SUSPENDED");
        assertThat(after.get("created_at")).isEqualTo(before.get("created_at"));
        assertThat(after.get("created_by_admin_id")).isEqualTo(before.get("created_by_admin_id"));
        // 다른 정비소·계정·고객·차량 관계는 그대로
        assertThat(jdbc.queryForObject("SELECT name FROM shop WHERE id = ?", String.class, shopB)).isEqualTo("B정비소" + suffix);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM staff WHERE shop_id = ?", Long.class, shopA)).isEqualTo(2L);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM staff WHERE login_id = 'hijack01'", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT shop_id FROM customer WHERE id = ?", Long.class, customer)).isEqualTo(shopA);
        assertThat(jdbc.queryForObject("SELECT customer_id FROM vehicle WHERE id = ? AND shop_id = ?", Long.class, vehicle, shopA)).isEqualTo(customer);
        // 정지는 그대로라 새 로그인은 여전히 막힌다
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"loginId\":\"" + ownerALogin + "\",\"password\":\"" + TEMP + "\"}"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error.code").value("SHOP_SUSPENDED"));

        // 다시 불러와도 바뀐 값(새로 고침 뒤 유지), 문자 초안(28)이 읽는 shop.api도 바뀐 이름·연락처
        em.clear();
        mvc.perform(get("/api/admin/shops/" + shopA).header("Authorization", admin))
            .andExpect(jsonPath("$.data.name").value("새이름" + suffix))
            .andExpect(jsonPath("$.data.phone").value("02-1234-5678"));
        ShopRef ref = shopReader.findById(shopA).orElseThrow();
        assertThat(ref.name()).isEqualTo("새이름" + suffix);
        assertThat(ref.phone()).isEqualTo("02-1234-5678");

        // 31 목록에는 여전히 연락처·사업자등록번호·주소가 없다
        String list = mvc.perform(get("/api/admin/shops").header("Authorization", admin))
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(list).doesNotContain("brn").doesNotContain("shopAddress").doesNotContain("02-1234-5678");
    }

    @Test
    @DisplayName("54: 같은 값이면 200·값·version·이력 그대로, 형식 오류 400·없는 정비소 404·경로 형식 400이면 아무것도 바꾸지 않는다")
    void sameValuesAndErrors() throws Exception {
        String admin = adminToken();
        String brn = TestBrns.unique();
        String first = "{ \"name\": \"A정비소" + suffix + "\", \"phone\": \"02-000-0000\", \"brn\": \"" + brn + "\", \"shopAddress\": \"주소 1\", \"version\": 0 }";
        String body = first.replace("\"version\": 0", "\"version\": 1");
        mvc.perform(patch("/api/admin/shops/" + shopA).header("Authorization", admin).contentType(MediaType.APPLICATION_JSON).content(first))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.version").value(1));
        em.flush();
        long logs = jdbc.queryForObject("SELECT COUNT(*) FROM shop_change_log WHERE shop_id = ?", Long.class, shopA);
        mvc.perform(patch("/api/admin/shops/" + shopA).header("Authorization", admin).contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.name").value("A정비소" + suffix))
            .andExpect(jsonPath("$.data.shopAddress").value("주소 1"))
            .andExpect(jsonPath("$.data.version").value(1));
        em.flush();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM shop_change_log WHERE shop_id = ?", Long.class, shopA)).isEqualTo(logs);

        mvc.perform(patch("/api/admin/shops/" + shopA).header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                .content("{ \"name\": \"바뀌면안됨\", \"phone\": \"02-000-0000\", \"brn\": \"\", \"shopAddress\": \"주소 1\", \"version\": 1 }"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("brn"))
            .andExpect(jsonPath("$.error.fieldErrors[0].reason").value("필수 입력입니다."));
        mvc.perform(patch("/api/admin/shops/999999999").header("Authorization", admin).contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        mvc.perform(get("/api/admin/shops/999999999").header("Authorization", admin))
            .andExpect(status().isNotFound());
        mvc.perform(patch("/api/admin/shops/abc").header("Authorization", admin).contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"));
        em.flush();
        assertThat(jdbc.queryForObject("SELECT name FROM shop WHERE id = ?", String.class, shopA)).isEqualTo("A정비소" + suffix);
    }

    @Test
    @DisplayName("X18: 사장·정비사 토큰으로 53·54 → 403 FORBIDDEN이고 값은 그대로, 토큰 없음 401")
    void infoForbiddenForShopAccounts() throws Exception {
        String body = "{ \"name\": \"빼앗김\", \"phone\": \"02-000-0000\", \"brn\": \"1234567890\", \"shopAddress\": \"주소\", \"version\": 0 }";
        for (String token : List.of(login(ownerALogin), login(mechanicALogin))) {
            mvc.perform(get("/api/admin/shops/" + shopA).header("Authorization", token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
            mvc.perform(patch("/api/admin/shops/" + shopA).header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
        }
        mvc.perform(patch("/api/admin/shops/" + shopA).contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.error.code").value("AUTH_REQUIRED"));
        assertThat(jdbc.queryForObject("SELECT name FROM shop WHERE id = ?", String.class, shopA)).isEqualTo("A정비소" + suffix);
    }

    @Test
    @DisplayName("54 동시 실행: 정보 수정이 읽은 뒤 다른 요청이 정지를 커밋해도, 54의 UPDATE는 네 칸만 써서 정지를 풀지 않는다(@DynamicUpdate)")
    void infoUpdateDoesNotOverwriteConcurrentStatusChange() {
        Shop shop = shopRepository.findById(shopA).orElseThrow(); // 54가 ACTIVE로 읽은 상태
        assertThat(shop.getStatus()).isEqualTo("ACTIVE");
        jdbc.update("UPDATE shop SET status = 'SUSPENDED' WHERE id = ?", shopA); // 그 사이 33이 커밋된 것과 같은 DB 상태

        shop.changeInfo("새이름" + suffix, "02-1234-5678", "1234567890", "주소");
        em.flush();

        Map<String, Object> row = jdbc.queryForMap("SELECT name, status FROM shop WHERE id = ?", shopA);
        assertThat(row.get("name")).isEqualTo("새이름" + suffix);
        assertThat(row.get("status")).isEqualTo("SUSPENDED");
    }

    @Test
    @DisplayName("D-104: 다른 정비소의 사업자등록번호는 32·54·68 모두 같은 409 CONFLICT + fieldErrors brn(하이픈·공백 무시), 아무것도 바뀌거나 생기지 않음")
    void duplicateBrnBlockedIn32And54And68() throws Exception {
        String admin = adminToken();
        String taken = TestBrns.unique();
        jdbc.update("UPDATE shop SET brn = ? WHERE id = ?", taken, shopB);

        // 54: 하이픈 넣은 같은 번호
        mvc.perform(patch("/api/admin/shops/" + shopA).header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                .content(infoBody("바뀌면안됨", TestBrns.hyphenated(taken), 0)))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("CONFLICT"))
            .andExpect(jsonPath("$.error.fieldErrors.length()").value(1))
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("brn"))
            .andExpect(jsonPath("$.error.fieldErrors[0].reason").value("다른 정비소에 등록된 사업자등록번호입니다."))
            .andExpect(jsonPath("$.error.details").isEmpty());

        // 68: 사장 A가 같은 번호로 저장(상태조회 전에 막힘)
        mvc.perform(put("/api/shop/profile").header("Authorization", login(ownerALogin)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"A정비소" + suffix + "\",\"phone\":\"02-000-0000\",\"ownerName\":\"김대표\",\"ownerPhone\":\"010-0000-0000\","
                    + "\"brn\":\"" + taken + "\",\"shopAddress\":\"서울 중구\",\"version\":0}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("CONFLICT"))
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("brn"));

        // 32: 같은 번호 + 이미 있는 사장 아이디 → 번호가 먼저(400 → 409 번호 → 409 아이디), 정비소·계정 안 생김
        long shopsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM shop", Long.class);
        mvc.perform(post("/api/admin/shops").header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                .content(openBody(" " + TestBrns.hyphenated(taken) + " ", ownerALogin)))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("brn"));
        // 번호 409는 정비소 행을 만들기 전에 막힌다. 아이디 409는 정비소 행을 만든 뒤 롤백되는데, 이 테스트는 트랜잭션 안이라 롤백이 보이지 않으므로
        // 개수는 여기서 본다(아이디 409의 롤백은 ShopOpenRollbackDbTest)
        em.flush();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM shop", Long.class)).isEqualTo(shopsBefore);
        // 번호가 새것이면 아이디 중복 409는 지금처럼 fieldErrors 없이
        mvc.perform(post("/api/admin/shops").header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                .content(openBody(TestBrns.unique(), ownerALogin)))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("CONFLICT"))
            .andExpect(jsonPath("$.error.fieldErrors.length()").value(0));
        em.flush();
        Map<String, Object> a = jdbc.queryForMap("SELECT name, brn, profile_version FROM shop WHERE id = ?", shopA);
        assertThat(a.get("name")).isEqualTo("A정비소" + suffix);
        assertThat(a.get("brn")).isEqualTo("");
        assertThat(((Number) a.get("profile_version")).intValue()).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM shop_change_log WHERE shop_id = ?", Long.class, shopA)).isZero();
    }

    @Test
    @DisplayName("D-104: 빈 값('')끼리는 중복이 아니고, 다른 정비소 번호를 SQL로 넣어도 DB가 막으며(V11), 자기 번호는 그대로 두고 저장된다")
    void emptyBrnAndOwnBrnAreAllowed() throws Exception {
        String admin = adminToken();
        // A·B 둘 다 V2 이전처럼 빈 번호에서 시작 — B가 새 번호를 넣어도 A의 빈 값과 비교하지 않는다
        String brn = TestBrns.unique();
        mvc.perform(patch("/api/admin/shops/" + shopB).header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                .content(infoBody("B정비소" + suffix, brn, 0)))
            .andExpect(status().isOk());

        // V11부터 다른 정비소와 같은 번호는 DB가 막는다(옛 중복 데이터는 V11 적용 전에 정리) — SQL로 직접 넣어도 1062
        assertThatThrownBy(() -> jdbc.update("UPDATE shop SET brn = ? WHERE id = ?", brn, shopA))
            .isInstanceOf(DuplicateKeyException.class);
        // A는 자기 번호를 그대로 두고 다른 칸을 고칠 수 있다(자기 행은 중복이 아니다)
        String brnA = TestBrns.unique();
        jdbc.update("UPDATE shop SET brn = ? WHERE id = ?", brnA, shopA);
        mvc.perform(patch("/api/admin/shops/" + shopA).header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                .content(infoBody("새이름" + suffix, TestBrns.hyphenated(brnA), 0)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.name").value("새이름" + suffix))
            .andExpect(jsonPath("$.data.version").value(1));
    }

    @Test
    @DisplayName("D-104: 54는 사장 68과 같은 version — 68 뒤의 낡은 54는 409, 54 뒤의 낡은 68도 409, 둘 다 아무것도 바꾸지 않음")
    void infoAndProfileShareVersion() throws Exception {
        String admin = adminToken();
        String owner = login(ownerALogin);
        String profile = "{\"name\":\"A정비소" + suffix + "\",\"phone\":\"02-000-0000\",\"ownerName\":\"김대표\",\"ownerPhone\":\"010-0000-0000\","
            + "\"brn\":\"\",\"shopAddress\":\"서울 중구\",\"version\":%d}";
        String brn = TestBrns.unique();

        // 관리자 54가 먼저(version 0 → 1)
        mvc.perform(patch("/api/admin/shops/" + shopA).header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                .content(infoBody("A정비소" + suffix, brn, 0)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.version").value(1));
        // 실제로는 요청마다 커밋된다. 테스트 트랜잭션 안에서는 68의 행 잠금(refresh)이 DB 값을 다시 읽으므로 54의 변경을 먼저 내보낸다
        em.flush();
        // 사장이 그 전에 읽은 version 0으로 68 → 409, 이름·번호 그대로
        mvc.perform(put("/api/shop/profile").header("Authorization", owner).contentType(MediaType.APPLICATION_JSON)
                .content(profile.formatted(0).replace("\"brn\":\"\"", "\"brn\":\"" + brn + "\"")))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("CONCURRENT_MODIFICATION"));
        // 사장이 다시 읽은 version 1로 68 → 2
        mvc.perform(put("/api/shop/profile").header("Authorization", owner).contentType(MediaType.APPLICATION_JSON)
                .content(profile.formatted(1).replace("\"brn\":\"\"", "\"brn\":\"" + brn + "\"")))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.version").value(2));
        // 관리자가 version 1로 54 → 409, 값 그대로
        mvc.perform(patch("/api/admin/shops/" + shopA).header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                .content(infoBody("바뀌면안됨", brn, 1)))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("CONCURRENT_MODIFICATION"));
        em.flush();
        assertThat(jdbc.queryForObject("SELECT name FROM shop WHERE id = ?", String.class, shopA)).isEqualTo("A정비소" + suffix);
        assertThat(jdbc.queryForObject("SELECT profile_version FROM shop WHERE id = ?", Integer.class, shopA)).isEqualTo(2);
    }

    @Test
    @DisplayName("D-104: 54가 바꾼 칸은 shop_change_log ADMIN(토큰의 관리자 id) — 이름·주소는 값, 사업자등록번호는 「변경됨」만, 연락처는 그대로라 없음")
    void infoUpdateLeavesAdminChangeLog() throws Exception {
        String admin = adminToken();
        long adminId = jdbc.queryForObject("SELECT id FROM platform_admin WHERE login_id = ?", Long.class, "adm_" + suffix);
        String brn = TestBrns.unique();

        mvc.perform(patch("/api/admin/shops/" + shopA).header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                .content(infoBody("새이름" + suffix, brn, 0)))
            .andExpect(status().isOk());
        em.flush();

        List<Map<String, Object>> rows = jdbc.queryForList(
            "SELECT field, actor_type, actor_id, before_value, after_value FROM shop_change_log WHERE shop_id = ? ORDER BY id", shopA);
        assertThat(rows).extracting(r -> r.get("field")).containsExactly("name", "brn", "shopAddress");
        assertThat(rows).allSatisfy(r -> {
            assertThat(r.get("actor_type")).isEqualTo("ADMIN");
            assertThat(((Number) r.get("actor_id")).longValue()).isEqualTo(adminId);
        });
        assertThat(rows.get(0).get("before_value")).isEqualTo("A정비소" + suffix);
        assertThat(rows.get(0).get("after_value")).isEqualTo("새이름" + suffix);
        assertThat(rows.get(1).get("before_value")).isNull();
        assertThat(rows.get(1).get("after_value")).isEqualTo("변경됨");
        assertThat(rows).noneSatisfy(r -> assertThat(String.valueOf(r.get("after_value"))).contains(brn));
        assertThat(rows.get(2).get("after_value")).isEqualTo("서울시 새길구 새길로 9");
    }

    // ---- helpers ----

    /** 54 본문: 연락처는 insertShop과 같은 값(바뀌지 않음), 주소는 고정 */
    private static String infoBody(String name, String brn, int version) {
        return "{ \"name\": \"" + name + "\", \"phone\": \"02-000-0000\", \"brn\": \"" + brn + "\","
            + " \"shopAddress\": \"서울시 새길구 새길로 9\", \"version\": " + version + " }";
    }

    /** 32 본문 */
    private String openBody(String brn, String ownerLogin) {
        return "{\"name\":\"개설" + suffix + "\",\"phone\":\"02-0000-0003\",\"brn\":\"" + brn + "\",\"shopAddress\":\"서울\","
            + "\"owner\":{\"loginId\":\"" + ownerLogin + "\",\"name\":\"새사장\",\"temporaryPassword\":\"" + TEMP + "\"}}";
    }


    private long insertCustomer(long shop) {
        jdbc.update("INSERT INTO customer (shop_id, name, phone, consent, created_at, updated_at) VALUES (?, ?, ?, TRUE, NOW(), NOW())",
            shop, "고객" + suffix, "010-0000-0000");
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private long insertVehicle(long shop, long customer) {
        jdbc.update("INSERT INTO vehicle (shop_id, customer_id, plate_number, model, created_at, updated_at) VALUES (?, ?, ?, ?, NOW(), NOW())",
            shop, customer, "99허" + suffix.substring(0, 4), "쏘나타");
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private String login(String loginId) throws Exception {
        String body = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"loginId\":\"" + loginId + "\",\"password\":\"" + TEMP + "\"}"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return "Bearer " + JsonPath.<String>read(body, "$.data.accessToken");
    }

    private String adminToken() throws Exception {
        String adminLogin = "adm_" + suffix;
        jdbc.update("INSERT INTO platform_admin (login_id, password_hash, name, created_at) VALUES (?, ?, ?, ?)",
            adminLogin, encoder.encode(TEMP), "관리자", LocalDateTime.now());
        String body = mvc.perform(post("/api/admin/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"loginId\":\"" + adminLogin + "\",\"password\":\"" + TEMP + "\"}"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return "Bearer " + JsonPath.<String>read(body, "$.data.accessToken");
    }

    private long insertShop(String name) {
        jdbc.update("INSERT INTO shop (name, phone, created_at) VALUES (?, ?, ?)", name, "02-000-0000", LocalDateTime.now());
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private void insertStaff(long shop, String loginId, String role) {
        jdbc.update("""
            INSERT INTO staff (shop_id, login_id, password_hash, name, role, password_change_required, created_at)
            VALUES (?, ?, ?, ?, ?, FALSE, ?)
            """, shop, loginId, encoder.encode(TEMP), loginId, role, LocalDateTime.now());
    }
}
