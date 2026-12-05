package com.wanted.chagok.seed;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.wanted.chagok.global.auth.TestTermsAgreement;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/**
 * 시연 시드 정비소의 사업장 필수정보가 시드만으로 완료 상태인지 본다(P2-E1 08 0.6 5번, chagok-backend#250 dyk816 리뷰).
 * 다른 시드 시험은 {@code TestShopProfile.completeAll}로 완료 상태를 덧씌워 시드가 빠져도 통과하므로, 이 시험만은 그 도우미를 쓰지 않는다.
 * 시드에 {@code profile_completed_at}·대표자·주소·운영시간 7행·{@code hours_effective_from}이 없으면 시드 사장이 업무 API에서
 * 403 {@code SHOP_PROFILE_REQUIRED}가 되어 여기서 실패한다 — 시드(softy20)가 먼저 develop에 들어와야 #250을 머지할 수 있다는 순서를 CI가 지킨다.
 * 약관(4번)은 시드가 일부러 남겨 두는 온보딩 단계라 {@code TestTermsAgreement}로 넘긴다(다른 시드 시험과 같음).
 */
@Tag("db")
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class DemoSeedShopProfileTest {

    private static final FileSystemResource SEED = new FileSystemResource("db/seed/demo_seed.sql");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private DataSource dataSource;

    @BeforeEach
    void applySeed() {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        Connection connection = DataSourceUtils.getConnection(dataSource);
        ScriptUtils.executeSqlScript(connection, new EncodedResource(SEED, StandardCharsets.UTF_8));
        TestTermsAgreement.agreeAllOwners(jdbc);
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
    @DisplayName("시드 사장은 시드만으로 사업장정보 완료 — 03 shopProfileRequired=false, 67 profileCompleted=true·today 있음, 업무 API(항목 목록) 200")
    void seedOwnerIsNotBlockedByShopProfileGuard(String loginId) throws Exception {
        String token = login(loginId);
        mvc.perform(get("/api/me").header("Authorization", token))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.shopProfileRequired").value(false));
        mvc.perform(get("/api/shop/profile").header("Authorization", token))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.profileCompleted").value(true))
            .andExpect(jsonPath("$.data.missingFields").isEmpty())
            .andExpect(jsonPath("$.data.today").exists());
        mvc.perform(get("/api/items").header("Authorization", token))
            .andExpect(status().isOk());
    }
}
