package com.wanted.chagok.global;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wanted.chagok.global.auth.TestJwts;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import com.wanted.chagok.global.auth.TestAccountFixture;

/**
 * 실제 보안 필터 체인·actuator로 URL 권한을 확인한다 (12 9장 ①~⑤, TEST E1~E5, 08 X9·X10, 06 5장).
 * 앱 전체가 뜨므로 MySQL이 필요하다({@code ./gradlew dbTest}, CI db-test). 토큰은 실행 중인 앱의 {@code chagok.jwt.secret}으로 서명한다.
 *
 * <p>정비소 소유 일치(X1~X8)는 각 도메인 이슈에서 본다. 아직 Controller가 없으므로 "보안을 통과한 요청"은 404 {@code NOT_FOUND}로 확인한다.
 */
@Tag("db")
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class EndpointGuardTest {

    @Autowired
    private MockMvc mvc;

    @Value("${chagok.jwt.secret}")
    private String secret;

    private final Instant later = Instant.now().plusSeconds(3_600);

    @Autowired
    private JdbcTemplate jdbc;

    private TestAccountFixture fixture;

    /** 08 0.6 1번: 토큰의 계정 행이 있어야 하므로 정비소·사장·정비사를 넣는다(트랜잭션 롤백). */
    @BeforeEach
    void insertAccounts() {
        fixture = TestAccountFixture.create(jdbc);
    }

    private String ownerToken() {
        return "Bearer " + TestJwts.sign(secret, TestJwts.staff(fixture.ownerId(), fixture.shopId(), "OWNER", later));
    }

    private String mechanicToken() {
        return "Bearer " + TestJwts.sign(secret, TestJwts.staff(fixture.mechanicId(), fixture.shopId(), "MECHANIC", later));
    }

    private String adminToken() {
        return "Bearer " + TestJwts.sign(secret, TestJwts.admin(1, later));
    }

    private static void expectError(ResultActions result, int status, String code) throws Exception {
        result.andExpect(status().is(status))
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.success").value(false))
            .andExpect(jsonPath("$.data").isEmpty())
            .andExpect(jsonPath("$.error.code").value(code))
            .andExpect(jsonPath("$.error.message").isNotEmpty())
            .andExpect(jsonPath("$.error.fieldErrors").isArray())
            .andExpect(jsonPath("$.error.fieldErrors").isEmpty())
            .andExpect(jsonPath("$.error.details").isEmpty());
    }

    @Test
    @DisplayName("E1 등록 안 된 경로 → 거부: 토큰 없으면 401, 어떤 역할 토큰이어도 403 (denyAll)")
    void e1_unregisteredPathIsDenied() throws Exception {
        expectError(mvc.perform(get("/internal/anything")), 401, "AUTH_REQUIRED");
        expectError(mvc.perform(get("/internal/anything").header("Authorization", ownerToken())), 403, "FORBIDDEN");
        expectError(mvc.perform(get("/internal/anything").header("Authorization", adminToken())), 403, "FORBIDDEN");
        expectError(mvc.perform(get("/actuator/env").header("Authorization", ownerToken())), 403, "FORBIDDEN");
        expectError(mvc.perform(post("/actuator/health")), 401, "AUTH_REQUIRED");
    }

    @Test
    @DisplayName("E2 토큰 없이 /api/**·/api/admin/** → 401 AUTH_REQUIRED (08 X10)")
    void e2_noTokenIsUnauthorized() throws Exception {
        expectError(mvc.perform(get("/api/home")), 401, "AUTH_REQUIRED");
        expectError(mvc.perform(get("/api/admin/shops")), 401, "AUTH_REQUIRED");
        expectError(mvc.perform(get("/api/home").header("Authorization", "Basic b3duZXJfYToxMjM0")), 401, "AUTH_REQUIRED");
    }

    @Test
    @DisplayName("만료·위조·형식 오류 토큰 → 401 AUTH_REQUIRED (08 0.3 토큰 없음·만료·위조)")
    void invalidTokensAreUnauthorized() throws Exception {
        String expired = "Bearer " + TestJwts.sign(secret, TestJwts.staff(1, 1, "OWNER", Instant.now().minusSeconds(5)));
        String forged = "Bearer " + TestJwts.sign(TestJwts.randomSecret(), TestJwts.staff(1, 1, "OWNER", later));
        String noShop = "Bearer " + TestJwts.sign(secret,
            TestJwts.staff(1, 1, "OWNER", later).claim("shopId", null));
        expectError(mvc.perform(get("/api/home").header("Authorization", expired)), 401, "AUTH_REQUIRED");
        expectError(mvc.perform(get("/api/home").header("Authorization", forged)), 401, "AUTH_REQUIRED");
        expectError(mvc.perform(get("/api/home").header("Authorization", "Bearer not.a.jwt")), 401, "AUTH_REQUIRED");
        expectError(mvc.perform(get("/api/home").header("Authorization", noShop)), 401, "AUTH_REQUIRED");
    }

    @Test
    @DisplayName("E3 서비스 관리자 토큰으로 /api/** → 403 FORBIDDEN (08 X9·X16)")
    void e3_adminCannotUseShopApi() throws Exception {
        expectError(mvc.perform(get("/api/customers").header("Authorization", adminToken())), 403, "FORBIDDEN");
        expectError(mvc.perform(get("/api/home").header("Authorization", adminToken())), 403, "FORBIDDEN");
        expectError(mvc.perform(get("/api/targets").header("Authorization", adminToken())), 403, "FORBIDDEN");
        // P1 연락·문자 초안(28·29): 새 경로도 /api/** 규칙으로 서비스 관리자 토큰을 막는다 (chagok-backend#138)
        expectError(mvc.perform(get("/api/targets/1/message-draft").header("Authorization", adminToken())), 403, "FORBIDDEN");
        expectError(postJson("/api/contacts", "{\"customerId\":1,\"result\":\"ABSENT\"}", adminToken()), 403, "FORBIDDEN");
        // P1-보완 55 방문 한 건(chagok-docs#317 03-3): 같은 /api/** 규칙(X18)
        expectError(mvc.perform(get("/api/vehicles/1/visits/00000000-0000-4000-8000-000000000001")
            .header("Authorization", adminToken())), 403, "FORBIDDEN");
    }

    @Test
    @DisplayName("E4 사장·정비사 토큰으로 /api/admin/** → 403 FORBIDDEN (06 4장)")
    void e4_shopAccountCannotUseAdminApi() throws Exception {
        expectError(mvc.perform(get("/api/admin/shops").header("Authorization", ownerToken())), 403, "FORBIDDEN");
        expectError(mvc.perform(get("/api/admin/shops").header("Authorization", mechanicToken())), 403, "FORBIDDEN");
        // 53·54 정비소 정보 조회·수정(chagok-docs#301)도 같은 /api/admin/** 규칙으로 막는다
        expectError(mvc.perform(get("/api/admin/shops/1").header("Authorization", ownerToken())), 403, "FORBIDDEN");
        expectError(mvc.perform(patch("/api/admin/shops/1").header("Authorization", mechanicToken())
            .contentType(MediaType.APPLICATION_JSON).content("{}")), 403, "FORBIDDEN");
        // 59 주소 검색·60 사업자 상태조회(chagok-docs#317 02-2): 외부 호출 전에 같은 /api/admin/** 규칙으로 막는다
        expectError(mvc.perform(get("/api/admin/address-search").param("keyword", "세종대로")
            .header("Authorization", ownerToken())), 403, "FORBIDDEN");
        expectError(postJson("/api/admin/business-status", "{\"brn\":\"1234567890\"}", mechanicToken()), 403, "FORBIDDEN");
        expectError(mvc.perform(get("/api/admin/address-search").param("keyword", "세종대로")), 401, "AUTH_REQUIRED");
        expectError(postJson("/api/admin/business-status", "{\"brn\":\"1234567890\"}", null), 401, "AUTH_REQUIRED");
    }

    @Test
    @DisplayName("57·58 운영 지원은 사장만: 정비사·서비스 관리자 403, 토큰 없음 401, 사장은 200 (P1-보완 04, chagok-docs#315 ⑯)")
    void insights_ownerOnly() throws Exception {
        for (String path : new String[] {"/api/insights/briefing", "/api/insights/report"}) {
            expectError(mvc.perform(get(path)), 401, "AUTH_REQUIRED");
            expectError(mvc.perform(get(path).header("Authorization", mechanicToken())), 403, "FORBIDDEN");
            expectError(mvc.perform(get(path).header("Authorization", adminToken())), 403, "FORBIDDEN");
            mvc.perform(get(path).header("Authorization", ownerToken())).andExpect(status().isOk());
        }
    }

    @Test
    @DisplayName("HEAD는 /api/** 어디서도 받지 않는다: 토큰 없음 401, 사장·정비사·관리자 403 — GET 전용 사장 규칙을 HEAD로 우회하지 못한다 (chagok-backend#274)")
    void headIsDeniedOnApi() throws Exception {
        for (String path : new String[] {"/api/customers/retention-due", "/api/staff", "/api/shop/address-search?keyword=x", "/api/home"}) {
            // HEAD 응답은 본문이 없는 것이 정상이라 상태 코드만 본다
            mvc.perform(head(path)).andExpect(status().isUnauthorized());
            mvc.perform(head(path).header("Authorization", mechanicToken())).andExpect(status().isForbidden());
            mvc.perform(head(path).header("Authorization", ownerToken())).andExpect(status().isForbidden());
            mvc.perform(head(path).header("Authorization", adminToken())).andExpect(status().isForbidden());
        }
    }

    @Test
    @DisplayName("E5 /actuator/health만 인증 없이 200")
    void e5_healthIsPublic() throws Exception {
        mvc.perform(get("/actuator/health"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("UP"));
    }

    private ResultActions postJson(String path, String json, String authorization) throws Exception {
        var request = post(path).contentType(MediaType.APPLICATION_JSON).content(json);
        if (authorization != null) {
            request = request.header("Authorization", authorization);
        }
        return mvc.perform(request);
    }

    /**
     * 보안 필터를 지나 Controller의 입력 검증에서 막힌 요청: 400 {@code INVALID_INPUT}이고 어느 입력이 틀렸는지
     * {@code fieldErrors}가 채워진다. 보안 오류용 {@link #expectError}는 {@code fieldErrors}가 비어 있어야 하므로 쓰지 않는다.
     */
    private static void expectValidationError(ResultActions result) throws Exception {
        result.andExpect(status().isBadRequest())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.success").value(false))
            .andExpect(jsonPath("$.data").isEmpty())
            .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
            .andExpect(jsonPath("$.error.fieldErrors").isNotEmpty());
    }

    @Test
    @DisplayName("C01 로그인 01·02는 토큰 없이 부를 수 있다: 보안이 막지 않고 Controller까지 가서 빈 본문은 400, 없는 계정은 401 LOGIN_FAILED")
    void c01_loginPathsArePublic() throws Exception {
        expectValidationError(postJson("/api/auth/login", "{}", null));
        expectValidationError(postJson("/api/admin/auth/login", "{}", null));
        expectError(postJson("/api/auth/login", "{\"loginId\":\"no_such_login_id\",\"password\":\"x\"}", null), 401, "LOGIN_FAILED");
        expectError(postJson("/api/admin/auth/login", "{\"loginId\":\"no_such_login_id\",\"password\":\"x\"}", null), 401, "LOGIN_FAILED");
    }

    @Test
    @DisplayName("로그인 요청에 만료·위조 토큰이 붙어 와도 로그인은 막히지 않는다 (401 AUTH_REQUIRED가 아니라 업무 응답)")
    void staleTokenOnLoginIsIgnored() throws Exception {
        String expired = "Bearer " + TestJwts.sign(secret, TestJwts.staff(1, 1, "OWNER", Instant.now().minusSeconds(5)));
        expectValidationError(postJson("/api/auth/login", "{}", expired));
        expectValidationError(postJson("/api/admin/auth/login", "{}", expired));
        expectValidationError(postJson("/api/auth/login", "{}", "Bearer not.a.jwt"));
    }

    @Test
    @DisplayName("공개는 로그인 두 경로·POST뿐: 다른 메서드·다른 경로는 토큰이 필요하다 (401 AUTH_REQUIRED)")
    void onlyTheTwoLoginPostsArePublic() throws Exception {
        expectError(mvc.perform(get("/api/auth/login")), 401, "AUTH_REQUIRED");
        expectError(postJson("/api/auth/login/extra", "{}", null), 401, "AUTH_REQUIRED");
        expectError(postJson("/api/admin/auth/other", "{}", null), 401, "AUTH_REQUIRED");
        expectError(mvc.perform(get("/api/me")), 401, "AUTH_REQUIRED");
    }

    @Test
    @DisplayName("X9 서비스 관리자 토큰으로 03 /api/me → 403 FORBIDDEN")
    void x9_adminCannotCallMe() throws Exception {
        expectError(mvc.perform(get("/api/me").header("Authorization", adminToken())), 403, "FORBIDDEN");
    }

    @Test
    @DisplayName("올바른 역할은 보안을 통과한다 (처리기가 없는 경로라 401·403이 아니라 404 NOT_FOUND)")
    void rightRolePassesSecurity() throws Exception {
        // 구현된 API(예: /api/home)는 실제 응답을 내므로 "보안은 통과했지만 처리기가 없다"를 보는 데 쓸 수 없다. 앞으로도 만들지 않을 경로를 쓴다
        expectError(mvc.perform(get("/api/no-such-endpoint").header("Authorization", ownerToken())), 404, "NOT_FOUND");
        expectError(mvc.perform(get("/api/no-such-endpoint").header("Authorization", mechanicToken())), 404, "NOT_FOUND");
        // 서비스 관리자 API(31~35)는 이제 구현돼 있어 /api/admin/shops는 실제 응답을 낸다 — 앞으로도 만들지 않을 관리자 경로를 쓴다
        expectError(mvc.perform(get("/api/admin/no-such-endpoint").header("Authorization", adminToken())), 404, "NOT_FOUND");
    }

    @Test
    @DisplayName("27 PATCH /api/items/{id}·56 POST /api/items는 사장만: 정비사·서비스 관리자 403, 토큰 없음 401, 사장은 보안을 통과(없는 id 404·빈 본문 400)")
    void item27_ownerOnly() throws Exception {
        String body = "{\"active\":false}";
        expectError(mvc.perform(patch("/api/items/999999").contentType(MediaType.APPLICATION_JSON).content(body)),
            401, "AUTH_REQUIRED");
        expectError(mvc.perform(patch("/api/items/999999").header("Authorization", mechanicToken())
            .contentType(MediaType.APPLICATION_JSON).content(body)), 403, "FORBIDDEN");
        expectError(mvc.perform(patch("/api/items/999999").header("Authorization", adminToken())
            .contentType(MediaType.APPLICATION_JSON).content(body)), 403, "FORBIDDEN");
        expectError(mvc.perform(patch("/api/items/999999").header("Authorization", ownerToken())
            .contentType(MediaType.APPLICATION_JSON).content(body)), 404, "NOT_FOUND");
        // 56 POST /api/items 새 항목 추가도 사장만(P1-보완 03-4, chagok-docs#316 ①). 사장은 보안을 통과해 빈 본문 400
        expectError(postJson("/api/items", "{}", null), 401, "AUTH_REQUIRED");
        expectError(postJson("/api/items", "{}", mechanicToken()), 403, "FORBIDDEN");
        expectError(postJson("/api/items", "{}", adminToken()), 403, "FORBIDDEN");
        expectValidationError(postJson("/api/items", "{}", ownerToken()));
        // 13(GET)은 정비사도 그대로 쓴다
        mvc.perform(get("/api/items").header("Authorization", mechanicToken())).andExpect(status().isOk());
    }

    @Test
    @DisplayName("77~81 부품 등록·수정·사용 안 함·다시 쓰기·입출고는 사장만: 정비사·서비스 관리자 403, 토큰 없음 401, 사장은 보안을 통과 (chagok-docs#335 E4)")
    void parts77to81_ownerOnly() throws Exception {
        String[] ownerOnlyPosts = {"/api/parts", "/api/parts/999999/deactivate", "/api/parts/999999/activate",
            "/api/parts/999999/movements"};
        for (String path : ownerOnlyPosts) {
            expectError(postJson(path, "{}", null), 401, "AUTH_REQUIRED");
            expectError(postJson(path, "{}", mechanicToken()), 403, "FORBIDDEN");
            expectError(postJson(path, "{}", adminToken()), 403, "FORBIDDEN");
        }
        // 사장은 보안을 통과한다: 77 빈 본문 400, 79 version 없음 400
        expectValidationError(postJson("/api/parts", "{}", ownerToken()));
        expectValidationError(postJson("/api/parts/999999/deactivate", "{}", ownerToken()));
        String body = "{\"name\":\"x\",\"version\":0}";
        expectError(mvc.perform(patch("/api/parts/999999").header("Authorization", mechanicToken())
            .contentType(MediaType.APPLICATION_JSON).content(body)), 403, "FORBIDDEN");
        expectError(mvc.perform(patch("/api/parts/999999").header("Authorization", adminToken())
            .contentType(MediaType.APPLICATION_JSON).content(body)), 403, "FORBIDDEN");
        expectError(mvc.perform(patch("/api/parts/999999").header("Authorization", ownerToken())
            .contentType(MediaType.APPLICATION_JSON).content(body)), 404, "NOT_FOUND");
        // 75·76·82 조회는 정비사도 쓴다(확정값 2 — 정비사는 S-08·S-11 부품 선택 칸에서 현재고를 본다). 서비스 관리자는 403(X16)
        mvc.perform(get("/api/parts").header("Authorization", mechanicToken())).andExpect(status().isOk());
        expectError(mvc.perform(get("/api/parts/999999").header("Authorization", mechanicToken())), 404, "NOT_FOUND");
        expectError(mvc.perform(get("/api/parts/999999/movements").header("Authorization", mechanicToken())),
            404, "NOT_FOUND");
        expectError(mvc.perform(get("/api/parts").header("Authorization", adminToken())), 403, "FORBIDDEN");
    }

    @Test
    @DisplayName("83·84 방문에 쓴 부품은 사장·정비사만(정비사의 84는 담당·3일을 서비스가 판정): 서비스 관리자 403, 토큰 없음 401, 사장·정비사는 보안을 통과 (chagok-docs#335 E4 2차)")
    void visitParts83_84_roles() throws Exception {
        String visit = "00000000-0000-4000-8000-000000000001";
        String path = "/api/vehicles/999999/visits/" + visit + "/parts";
        String empty = "{\"parts\":[]}";
        expectError(mvc.perform(get(path)), 401, "AUTH_REQUIRED");
        expectError(mvc.perform(put(path).contentType(MediaType.APPLICATION_JSON).content(empty)), 401, "AUTH_REQUIRED");
        expectError(mvc.perform(get(path).header("Authorization", adminToken())), 403, "FORBIDDEN");
        expectError(mvc.perform(put(path).header("Authorization", adminToken())
            .contentType(MediaType.APPLICATION_JSON).content(empty)), 403, "FORBIDDEN");
        // 사장·정비사는 보안을 통과한다: 없는 차량은 404(다른 정비소 차량과 같은 응답, X)
        for (String token : new String[] {ownerToken(), mechanicToken()}) {
            expectError(mvc.perform(get(path).header("Authorization", token)), 404, "NOT_FOUND");
            expectError(mvc.perform(put(path).header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content(empty)), 404, "NOT_FOUND");
        }
        // 형식 400: 목록을 빼면 필수, visitKey 형식이 틀리면 field visitKey
        expectValidationError(mvc.perform(put(path).header("Authorization", ownerToken())
            .contentType(MediaType.APPLICATION_JSON).content("{}")));
        expectValidationError(mvc.perform(get("/api/vehicles/999999/visits/not-a-uuid/parts")
            .header("Authorization", ownerToken())));
    }

    @Test
    @DisplayName("61 GET /api/vehicle-models는 사장·정비사 200(차량 없는 정비소는 빈 목록·0), 서비스 관리자 403, 토큰 없음 401 (chagok-docs#317)")
    void vehicleModels61_roles() throws Exception {
        for (String token : new String[] {ownerToken(), mechanicToken()}) {
            mvc.perform(get("/api/vehicle-models").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty())
                .andExpect(jsonPath("$.data.totalModels").value(0));
        }
        expectError(mvc.perform(get("/api/vehicle-models").header("Authorization", adminToken())), 403, "FORBIDDEN");
        expectError(mvc.perform(get("/api/vehicle-models")), 401, "AUTH_REQUIRED");
    }

    @Test
    @DisplayName("62~65 문자 템플릿은 사장만: 정비사·서비스 관리자 403, 토큰 없음 401, 사장은 보안을 통과 (P2-A2)")
    void messageTemplates_ownerOnly() throws Exception {
        String body = "{\"body\":\"{차량목록}\",\"version\":0}";
        // 토큰 없음 401
        expectError(mvc.perform(get("/api/message-templates")), 401, "AUTH_REQUIRED");
        expectError(mvc.perform(put("/api/message-templates/CYCLE").contentType(MediaType.APPLICATION_JSON).content(body)),
            401, "AUTH_REQUIRED");
        expectError(mvc.perform(delete("/api/message-templates/CYCLE")), 401, "AUTH_REQUIRED");
        expectError(postJson("/api/message-templates/preview", "{\"type\":\"CYCLE\",\"body\":\"{차량목록}\"}", null), 401,
            "AUTH_REQUIRED");
        // 정비사·서비스 관리자 403
        for (String token : new String[] {mechanicToken(), adminToken()}) {
            expectError(mvc.perform(get("/api/message-templates").header("Authorization", token)), 403, "FORBIDDEN");
            expectError(mvc.perform(put("/api/message-templates/CYCLE").header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content(body)), 403, "FORBIDDEN");
            expectError(mvc.perform(delete("/api/message-templates/CYCLE").header("Authorization", token)), 403, "FORBIDDEN");
            expectError(postJson("/api/message-templates/preview", "{\"type\":\"CYCLE\",\"body\":\"{차량목록}\"}", token), 403,
                "FORBIDDEN");
        }
        // 사장은 보안을 통과한다
        mvc.perform(get("/api/message-templates").header("Authorization", ownerToken())).andExpect(status().isOk());
        expectValidationError(postJson("/api/message-templates/preview", "{}", ownerToken()));
        // 문자 초안 28은 정비사도 그대로 쓴다(보안을 통과해 없는 고객 404)
        expectError(mvc.perform(get("/api/targets/999999/message-draft").header("Authorization", mechanicToken())), 404,
            "NOT_FOUND");
    }

    @Test
    @DisplayName("P2-E1 68·70·71·72·73은 사장만(정비사·서비스 관리자 403, 토큰 없음 401), 67·69는 사장·정비사 200·서비스 관리자 403 (chagok-docs#335 E1 계약 2장)")
    void shopProfileE1_roles() throws Exception {
        String[][] ownerOnly = {
            {"PUT", "/api/shop/profile"}, {"PUT", "/api/shop/business-hours"}, {"POST", "/api/shop/closures"},
            {"DELETE", "/api/shop/closures/2099-01-01"}, {"GET", "/api/shop/address-search?keyword=%EC%84%B8%EC%A2%85"}};
        for (String[] api : ownerOnly) {
            expectError(e1(api[0], api[1], null), 401, "AUTH_REQUIRED");
            expectError(e1(api[0], api[1], mechanicToken()), 403, "FORBIDDEN");
            expectError(e1(api[0], api[1], adminToken()), 403, "FORBIDDEN");
        }
        // 사장은 보안을 통과한다: 빈 본문 68 → 400, 없는 휴무 72 → 404
        expectValidationError(e1("PUT", "/api/shop/profile", ownerToken()));
        expectError(e1("DELETE", "/api/shop/closures/2099-01-01", ownerToken()), 404, "NOT_FOUND");
        for (String token : new String[] {ownerToken(), mechanicToken()}) {
            mvc.perform(get("/api/shop/profile").header("Authorization", token)).andExpect(status().isOk());
            mvc.perform(get("/api/shop/business-hours").header("Authorization", token)).andExpect(status().isOk());
        }
        expectError(mvc.perform(get("/api/shop/profile").header("Authorization", adminToken())), 403, "FORBIDDEN");
    }

    private ResultActions e1(String method, String path, String token) throws Exception {
        var request = org.springframework.test.web.servlet.request.MockMvcRequestBuilders
            .request(org.springframework.http.HttpMethod.valueOf(method), java.net.URI.create(path))
            .contentType(MediaType.APPLICATION_JSON).content("{}");
        if (token != null) {
            request.header("Authorization", token);
        }
        return mvc.perform(request);
    }
}
