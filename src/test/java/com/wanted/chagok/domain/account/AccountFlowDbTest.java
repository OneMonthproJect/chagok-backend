package com.wanted.chagok.domain.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.wanted.chagok.global.auth.TestShopProfile;
import com.wanted.chagok.global.auth.TestTermsAgreement;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/**
 * 계정 상태 확인과 API 24·52·35를 실제 보안 필터·MySQL로 이어서 본다 (08 0.6·8.1, X18~X21, 04 F-AUTH-03·04). 로그인으로 받은 토큰이
 * 비밀번호 변경·약관 동의 전후로 같은 토큰인 채 응답이 바뀌는지가 핵심이다. 앱 전체가 뜨므로 MySQL이 필요하다({@code ./gradlew dbTest}).
 * 계정은 이 테스트가 직접 넣고(시드 의존 없음) 트랜잭션이 롤백한다.
 */
@Tag("db")
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AccountFlowDbTest {

    private static final String TEMP = "Temp#1234";
    private static final String NEW = "NewPass#99";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PasswordEncoder encoder;

    @jakarta.persistence.PersistenceContext
    private jakarta.persistence.EntityManager em;

    private final String suffix = UUID.randomUUID().toString().substring(0, 8);
    private long shopA;
    private long shopB;
    private String ownerLogin;
    private String mechanicLogin;
    private String ownerBLogin;
    private long ownerAId;

    @BeforeEach
    void data() {
        shopA = insertShop("A정비소" + suffix);
        shopB = insertShop("B정비소" + suffix);
        ownerLogin = "own_" + suffix;
        mechanicLogin = "mec_" + suffix;
        ownerBLogin = "ownb_" + suffix;
        ownerAId = insertStaff(shopA, ownerLogin, "OWNER", true);
        insertStaff(shopA, mechanicLogin, "MECHANIC", false);
        insertStaff(shopB, ownerBLogin, "OWNER", false);
    }

    @Test
    @DisplayName("L: 임시 비밀번호 사장 — me만 열리고 다른 API는 403 PASSWORD_CHANGE_REQUIRED, 24 이후 같은 토큰으로 약관 단계, 52 이후 사업장정보 단계(P2-E1), 완료 뒤 모두 열림")
    void ownerWalksThroughPasswordThenTerms() throws Exception {
        String token = login(ownerLogin, TEMP);

        mvc.perform(get("/api/me").header("Authorization", token))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.passwordChangeRequired").value(true))
            .andExpect(jsonPath("$.data.termsAgreementRequired").value(true));
        mvc.perform(get("/api/items").header("Authorization", token))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error.code").value("PASSWORD_CHANGE_REQUIRED"));
        mvc.perform(post("/api/me/terms-agreement").header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"termsVersion\":\"" + TestTermsAgreement.CURRENT_VERSION + "\"}"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error.code").value("PASSWORD_CHANGE_REQUIRED"));

        // 현재 비밀번호가 틀리면 400이고 그대로다
        mvc.perform(post("/api/me/password").header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"wrong\",\"newPassword\":\"" + NEW + "\"}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("currentPassword"));

        mvc.perform(post("/api/me/password").header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"" + TEMP + "\",\"newPassword\":\"" + NEW + "\"}"))
            .andExpect(status().isOk());

        // 같은 토큰: 이제 약관 단계
        mvc.perform(get("/api/items").header("Authorization", token))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error.code").value("TERMS_AGREEMENT_REQUIRED"));
        mvc.perform(post("/api/me/terms-agreement").header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"termsVersion\":\"" + TestTermsAgreement.CURRENT_VERSION + "\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.shopId").value(shopA));
        // 동의하면 곧바로 5번 단계라 다시 누르면 52도 막힌다(P2-E1 계약 3장 허용 표에 52 없음). 기록은 하나 그대로
        mvc.perform(post("/api/me/terms-agreement").header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"termsVersion\":\"" + TestTermsAgreement.CURRENT_VERSION + "\"}"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error.code").value("SHOP_PROFILE_REQUIRED"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM terms_agreement WHERE shop_id = ?", Long.class, shopA)).isEqualTo(1L);

        // 같은 토큰: 이제 사업장 필수정보 단계(P2-E1, 08 0.6 새 5번). 03·67은 열려 있고 업무 API는 막힌다
        mvc.perform(get("/api/items").header("Authorization", token))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error.code").value("SHOP_PROFILE_REQUIRED"));
        mvc.perform(get("/api/me").header("Authorization", token))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.shopProfileRequired").value(true));
        mvc.perform(get("/api/shop/profile").header("Authorization", token)).andExpect(status().isOk());
        TestShopProfile.complete(jdbc, shopA); // 입력 흐름(68·70)은 ShopProfileDbTest가 본다
        em.flush();
        em.clear(); // 로그인 때 읽어 둔 정비소 Entity가 JDBC로 바꾼 완료 시각을 가리지 않게(요청이 시험 트랜잭션에 합류)

        mvc.perform(get("/api/items").header("Authorization", token)).andExpect(status().isOk());

        // 새 비밀번호로만 로그인된다
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"loginId\":\"" + ownerLogin + "\",\"password\":\"" + TEMP + "\"}"))
            .andExpect(status().isUnauthorized());
        login(ownerLogin, NEW);
    }

    @Test
    @DisplayName("52: 현재와 다른 버전 400, 정비사 403(정비사는 약관 대상이 아니라 CRM이 바로 열림)")
    void termsVersionMismatchAndMechanic() throws Exception {
        mvc.perform(post("/api/me/password").header("Authorization", login(ownerLogin, TEMP))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"" + TEMP + "\",\"newPassword\":\"" + NEW + "\"}"))
            .andExpect(status().isOk());
        String owner = login(ownerLogin, NEW);
        mvc.perform(post("/api/me/terms-agreement").header("Authorization", owner)
                .contentType(MediaType.APPLICATION_JSON).content("{\"termsVersion\":\"1999-01-01\"}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("termsVersion"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM terms_agreement WHERE shop_id = ?", Long.class, shopA)).isZero();

        String mechanic = login(mechanicLogin, TEMP);
        mvc.perform(get("/api/items").header("Authorization", mechanic)).andExpect(status().isOk());
        mvc.perform(post("/api/me/terms-agreement").header("Authorization", mechanic)
                .contentType(MediaType.APPLICATION_JSON).content("{\"termsVersion\":\"" + TestTermsAgreement.CURRENT_VERSION + "\"}"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("순서: 상태 확인이 역할 규칙보다 먼저 — 임시 비밀번호 정비사가 사장 전용 52를 부르면 FORBIDDEN이 아니라 PASSWORD_CHANGE_REQUIRED (08 0.6)")
    void statusCheckRunsBeforeRoleRule() throws Exception {
        jdbc.update("UPDATE staff SET password_change_required = TRUE WHERE login_id = ?", mechanicLogin);
        String mechanic = login(mechanicLogin, TEMP);

        mvc.perform(post("/api/me/terms-agreement").header("Authorization", mechanic)
                .contentType(MediaType.APPLICATION_JSON).content("{\"termsVersion\":\"" + TestTermsAgreement.CURRENT_VERSION + "\"}"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error.code").value("PASSWORD_CHANGE_REQUIRED"));
    }

    @Test
    @DisplayName("X18: 약관 동의 전 사장이 관리자 API를 부르면 상태 코드가 아니라 FORBIDDEN (관리자 경로는 상태 확인을 거치지 않는다)")
    void ownerBeforeTermsOnAdminApiIsForbidden() throws Exception {
        String owner = login(ownerLogin, TEMP); // 임시 비밀번호·약관 미동의 상태

        mvc.perform(post("/api/admin/shops/" + shopA + "/owner-password-reset").header("Authorization", owner)
                .contentType(MediaType.APPLICATION_JSON).content("{\"temporaryPassword\":\"Reset#5678\"}"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("35: 관리자 재발급 → 이미 받은 사장 토큰도 다음 요청부터 403 PASSWORD_CHANGE_REQUIRED, 정비소·계정은 그대로, 다른 정비소 사장 영향 없음 (X20)")
    void adminResetBlocksExistingOwnerToken() throws Exception {
        TestTermsAgreement.agreeAllOwners(jdbc);
        TestShopProfile.completeAll(jdbc);
        jdbc.update("UPDATE staff SET password_change_required = FALSE WHERE id = ?", ownerAId);
        String owner = login(ownerLogin, TEMP);
        String ownerB = login(ownerBLogin, TEMP);
        mvc.perform(get("/api/items").header("Authorization", owner)).andExpect(status().isOk());

        String admin = adminToken();
        mvc.perform(post("/api/admin/shops/" + shopA + "/owner-password-reset").header("Authorization", admin)
                .contentType(MediaType.APPLICATION_JSON).content("{\"temporaryPassword\":\"Reset#5678\"}"))
            .andExpect(status().isOk());

        mvc.perform(get("/api/items").header("Authorization", owner))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error.code").value("PASSWORD_CHANGE_REQUIRED"));
        mvc.perform(get("/api/items").header("Authorization", ownerB)).andExpect(status().isOk());
        login(ownerLogin, "Reset#5678");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM staff WHERE shop_id = ?", Long.class, shopA)).isEqualTo(2L);

        // 없는 정비소 404, 사장·정비사 토큰은 403 (X18)
        mvc.perform(post("/api/admin/shops/999999999/owner-password-reset").header("Authorization", admin)
                .contentType(MediaType.APPLICATION_JSON).content("{\"temporaryPassword\":\"Reset#5678\"}"))
            .andExpect(status().isNotFound());
        mvc.perform(post("/api/admin/shops/" + shopA + "/owner-password-reset").header("Authorization", ownerB)
                .contentType(MediaType.APPLICATION_JSON).content("{\"temporaryPassword\":\"Reset#5678\"}"))
            .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("계정 행이 지워진 뒤의 토큰은 401 AUTH_REQUIRED (08 0.6 1번)")
    void tokenOfDeletedStaffIsUnauthorized() throws Exception {
        TestTermsAgreement.agreeAllOwners(jdbc);
        TestShopProfile.completeAll(jdbc);
        jdbc.update("UPDATE staff SET password_change_required = FALSE WHERE id = ?", ownerAId);
        String mechanic = login(mechanicLogin, TEMP);
        jdbc.update("DELETE FROM staff WHERE login_id = ?", mechanicLogin);
        em.clear(); // MockMvc 요청은 테스트와 같은 트랜잭션·영속성 컨텍스트를 쓴다: 지운 행이 캐시에 남아 보이지 않게

        mvc.perform(get("/api/items").header("Authorization", mechanic))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.error.code").value("AUTH_REQUIRED"));
    }

    @Test
    @DisplayName("정지된 정비소는 로그인 단계에서 403 SHOP_SUSPENDED, 비밀번호가 틀리면 401 LOGIN_FAILED")
    void suspendedShopCannotLogIn() throws Exception {
        jdbc.update("UPDATE shop SET status = 'SUSPENDED' WHERE id = ?", shopB);

        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"loginId\":\"" + ownerBLogin + "\",\"password\":\"" + TEMP + "\"}"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error.code").value("SHOP_SUSPENDED"));
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"loginId\":\"" + ownerBLogin + "\",\"password\":\"wrong\"}"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.error.code").value("LOGIN_FAILED"));
    }

    // ---- helpers ----

    private String login(String loginId, String password) throws Exception {
        String body = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"loginId\":\"" + loginId + "\",\"password\":\"" + password + "\"}"))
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

    private long insertStaff(long shop, String loginId, String role, boolean passwordChangeRequired) {
        jdbc.update("""
            INSERT INTO staff (shop_id, login_id, password_hash, name, role, password_change_required, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            """, shop, loginId, encoder.encode(TEMP), loginId, role, passwordChangeRequired, LocalDateTime.now());
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }
}
