package com.wanted.chagok.seed;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.wanted.chagok.global.auth.TestTermsAgreement;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/**
 * 시연 시드 정비소의 사업장 필수정보가 시드만으로 완료 상태인지 본다(P2-E1 08 0.6 5번, chagok-backend#250 dyk816 리뷰).
 * 다른 시드 시험은 {@code TestShopProfile.completeAll}로 완료 상태를 덧씌워 시드가 빠져도 통과하므로, 이 시험만은 그 도우미를 쓰지 않는다.
 * 시드에 {@code profile_completed_at}·대표자·주소·운영시간 7행·{@code hours_effective_from}이 없으면 시드 사장이 업무 API에서
 * 403 {@code SHOP_PROFILE_REQUIRED}가 되어 여기서 실패한다 — 시드(softy20)가 먼저 develop에 들어와야 #250을 머지할 수 있다는 순서를 CI가 지킨다.
 * 약관(4번): A·B는 시드에 동의 기록이 있어(#259) 이 시험도 {@code TestTermsAgreement} 없이 통과해야 한다. 정비소 C(owner_c)는 일부러 최초 로그인 상태로 둔
 * 정비소라 비밀번호 변경(24) → 약관 동의(52) → 사업장 필수정보(67) 순서로 막히는지 본다.
 */
@Tag("db")
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class DemoSeedShopProfileTest {

    /** 시험 안에서 owner_c에 설정하는 값과 바꿀 값(POL-141 규칙). 시드의 임시 비밀번호가 아니다 */
    private static final String TEMP = "Temp#1234";
    private static final String NEW = "NewPass#99";

    private static final FileSystemResource SEED = new FileSystemResource("db/seed/demo_seed.sql");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private PasswordEncoder encoder;

    private JdbcTemplate jdbc;

    @BeforeEach
    void applySeed() {
        jdbc = new JdbcTemplate(dataSource);
        Connection connection = DataSourceUtils.getConnection(dataSource);
        ScriptUtils.executeSqlScript(connection, new EncodedResource(SEED, StandardCharsets.UTF_8));
    }

    private String login(String loginId) throws Exception {
        String body = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"loginId\":\"" + loginId + "\",\"password\":\"1234\"}"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return "Bearer " + JsonPath.<String>read(body, "$.data.accessToken");
    }

    @ParameterizedTest
    @ValueSource(strings = {"owner_a", "owner_b"})
    @DisplayName("시드 사장 A·B는 시드만으로 약관 동의·사업장정보 완료 — 03 termsAgreementRequired=false·shopProfileRequired=false, 67 profileCompleted=true·today 있음, 업무 API(항목 목록) 200")
    void seedOwnerIsNotBlockedByShopProfileGuard(String loginId) throws Exception {
        String token = login(loginId);
        mvc.perform(get("/api/me").header("Authorization", token))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.passwordChangeRequired").value(false))
            .andExpect(jsonPath("$.data.termsAgreementRequired").value(false))
            .andExpect(jsonPath("$.data.shopProfileRequired").value(false));
        mvc.perform(get("/api/shop/profile").header("Authorization", token))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.profileCompleted").value(true))
            .andExpect(jsonPath("$.data.missingFields").isEmpty())
            .andExpect(jsonPath("$.data.today").exists());
        mvc.perform(get("/api/items").header("Authorization", token))
            .andExpect(status().isOk());
    }

    @Test
    @DisplayName("정비소 C 최초 로그인: 03 비밀번호 변경 필요(다른 API 403) → 24 변경 → 03 약관 필요 → 52 동의 → 03 사업장 필수정보 필요(ownerName·ownerPhone·businessHours) → 67만 열림")
    void ownerCWalksTheFirstLoginSteps() throws Exception {
        // 시드의 임시 비밀번호 원문은 시험이 모른다 — 시험 트랜잭션 안에서 비밀번호를 설정한다(끝나면 롤백)
        jdbc.update("UPDATE staff SET password_hash = ? WHERE login_id = 'owner_c'", encoder.encode(TEMP));
        long shopC = jdbc.queryForObject("SELECT shop_id FROM staff WHERE login_id = 'owner_c'", Long.class);
        String token = login("owner_c", TEMP);

        // 1단계: 비밀번호 변경 필요. 03만 열리고 업무 API는 PASSWORD_CHANGE_REQUIRED
        mvc.perform(get("/api/me").header("Authorization", token))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.passwordChangeRequired").value(true))
            .andExpect(jsonPath("$.data.termsAgreementRequired").value(true));
        mvc.perform(get("/api/items").header("Authorization", token))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error.code").value("PASSWORD_CHANGE_REQUIRED"));

        // 24: 변경
        mvc.perform(post("/api/me/password").header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"" + TEMP + "\",\"newPassword\":\"" + NEW + "\"}"))
            .andExpect(status().isOk());

        // 2단계: 약관 동의 필요(같은 토큰). 03·24·52만 허용
        mvc.perform(get("/api/me").header("Authorization", token))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.passwordChangeRequired").value(false))
            .andExpect(jsonPath("$.data.termsAgreementRequired").value(true));
        mvc.perform(get("/api/items").header("Authorization", token))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error.code").value("TERMS_AGREEMENT_REQUIRED"));

        // 52: 동의 (현재 약관 버전)
        mvc.perform(post("/api/me/terms-agreement").header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                .content("{\"termsVersion\":\"" + TestTermsAgreement.CURRENT_VERSION + "\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.shopId").value(shopC));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM terms_agreement WHERE shop_id = ?", Long.class, shopC)).isEqualTo(1L);

        // 3단계: 사업장 필수정보 필요. 03·67은 열리고 업무 API는 막힌다
        mvc.perform(get("/api/me").header("Authorization", token))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.termsAgreementRequired").value(false))
            .andExpect(jsonPath("$.data.shopProfileRequired").value(true));
        mvc.perform(get("/api/items").header("Authorization", token))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error.code").value("SHOP_PROFILE_REQUIRED"));
        // 67: 이름·사업자번호·주소는 시드에 있고, 대표자·전화번호·운영시간이 비어 있다
        String profile = mvc.perform(get("/api/shop/profile").header("Authorization", token))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.profileCompleted").value(false))
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        List<String> missing = JsonPath.read(profile, "$.data.missingFields");
        assertThat(missing).containsExactlyInAnyOrder("ownerName", "ownerPhone", "businessHours");
    }

    @Test
    @DisplayName("정비소 C 시드 비밀번호는 1234로 로그인되지 않는다 (임시 비밀번호는 시연 비밀번호와 다르다)")
    void ownerCRejectsDemoPassword() throws Exception {
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"loginId\":\"owner_c\",\"password\":\"1234\"}"))
            .andExpect(status().isUnauthorized());
    }

    private String login(String loginId, String password) throws Exception {
        String body = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"loginId\":\"" + loginId + "\",\"password\":\"" + password + "\"}"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return "Bearer " + JsonPath.<String>read(body, "$.data.accessToken");
    }
}
