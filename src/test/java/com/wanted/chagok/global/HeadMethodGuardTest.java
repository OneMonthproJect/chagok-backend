package com.wanted.chagok.global;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wanted.chagok.domain.account.controller.StaffController;
import com.wanted.chagok.domain.account.service.AccountService;
import com.wanted.chagok.domain.account.service.StaffService;
import com.wanted.chagok.domain.shop.controller.ShopProfileController;
import com.wanted.chagok.domain.shop.service.ShopHoursService;
import com.wanted.chagok.domain.shop.service.ShopLookupService;
import com.wanted.chagok.domain.shop.service.ShopProfileService;
import com.wanted.chagok.global.auth.TestAccountStatusConfig;
import com.wanted.chagok.global.auth.TestJwts;
import com.wanted.chagok.global.config.ClockConfig;
import com.wanted.chagok.global.config.JacksonConfig;
import com.wanted.chagok.global.config.SecurityConfig;
import com.wanted.chagok.global.error.GlobalExceptionHandler;
import com.wanted.chagok.screen.lifecycle.controller.RetentionController;
import com.wanted.chagok.screen.lifecycle.service.RetentionService;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * HEAD 메서드가 사장 전용 규칙을 우회하지 못하는지 — 실제 {@code SecurityConfig}를 거친다 (L3: 권한, chagok-backend#274).
 * Spring MVC는 HEAD를 GET 핸들러에 연결한다. 사장 전용 규칙이 {@code HttpMethod.GET}에만 걸려 있으면 HEAD는 {@code /api/**}(사장·정비사)
 * 규칙으로 가서, 정비사 토큰으로 사장 전용 핸들러가 실행된다. 정비소 API의 HEAD는 쓰는 곳이 없으므로 통째로 거부한다.
 * 서비스는 목이라 DB가 필요 없다. 실제 필터 체인 전체(계정 상태 확인 포함)는 {@link EndpointGuardTest}(dbTest)에서 본다.
 */
@WebMvcTest({StaffController.class, RetentionController.class, ShopProfileController.class})
@Import({SecurityConfig.class, TestAccountStatusConfig.class, ClockConfig.class, JacksonConfig.class, GlobalExceptionHandler.class})
@TestPropertySource(properties = "chagok.jwt.secret=" + HeadMethodGuardTest.SECRET)
class HeadMethodGuardTest {

    static final String SECRET = "test-secret-test-secret-test-secret-0123456789";

    /** GET만 사장 전용 규칙이 걸려 있던 세 경로 (08 48, 24 직원 목록, 73 주소 검색) */
    private static final String[] OWNER_ONLY_GET_PATHS = {
        "/api/customers/retention-due", "/api/staff", "/api/shop/address-search?keyword=%EC%84%B8%EC%A2%85"};

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private StaffService staffService;

    @MockitoBean
    private AccountService accountService;

    @MockitoBean
    private RetentionService retentionService;

    @MockitoBean
    private ShopProfileService shopProfileService;

    @MockitoBean
    private ShopHoursService shopHoursService;

    @MockitoBean
    private ShopLookupService shopLookupService;

    private static String token(String role) {
        return "Bearer " + TestJwts.sign(SECRET, TestJwts.staff(7, 1, role, Instant.now().plusSeconds(3_600)));
    }

    private static String admin() {
        return "Bearer " + TestJwts.sign(SECRET, TestJwts.admin(1, Instant.now().plusSeconds(3_600)));
    }

    private static void expectError(ResultActions result, int status, String code) throws Exception {
        result.andExpect(status().is(status)).andExpect(jsonPath("$.error.code").value(code));
    }

    @Test
    @DisplayName("정비사 토큰의 HEAD는 사장 전용 세 경로에서 403이고 핸들러·서비스에 닿지 않는다")
    void mechanicHeadIsForbiddenOnOwnerOnlyPaths() throws Exception {
        for (String path : OWNER_ONLY_GET_PATHS) {
            mvc.perform(head(path).header("Authorization", token("MECHANIC"))).andExpect(status().isForbidden());
        }
        verifyNoInteractions(staffService, accountService, retentionService, shopProfileService, shopHoursService, shopLookupService);
    }

    @Test
    @DisplayName("사장 토큰의 HEAD도 403이다 — 정비소 API는 HEAD를 받지 않는다")
    void ownerHeadIsForbiddenToo() throws Exception {
        for (String path : OWNER_ONLY_GET_PATHS) {
            mvc.perform(head(path).header("Authorization", token("OWNER"))).andExpect(status().isForbidden());
        }
        mvc.perform(head("/api/staff/assignees").header("Authorization", token("OWNER"))).andExpect(status().isForbidden());
        verifyNoInteractions(staffService, retentionService, shopLookupService);
    }

    @Test
    @DisplayName("토큰 없는 HEAD는 401, 서비스 관리자 토큰의 HEAD는 403")
    void headWithoutTokenOrAsAdmin() throws Exception {
        for (String path : OWNER_ONLY_GET_PATHS) {
            mvc.perform(head(path)).andExpect(status().isUnauthorized());
            mvc.perform(head(path).header("Authorization", admin())).andExpect(status().isForbidden());
        }
        verifyNoInteractions(staffService, retentionService, shopLookupService);
    }

    @Test
    @DisplayName("GET은 그대로다 — 정비사는 403, 사장은 보안을 통과한다 (HEAD만 막는다)")
    void getKeepsWorking() throws Exception {
        for (String path : OWNER_ONLY_GET_PATHS) {
            expectError(mvc.perform(get(path).header("Authorization", token("MECHANIC"))), 403, "FORBIDDEN");
            expectError(mvc.perform(get(path)), 401, "AUTH_REQUIRED");
            // 서비스가 목이라 본문은 비어 있지만 403·401이 아니면 보안은 통과한 것이다
            int ownerStatus = mvc.perform(get(path).header("Authorization", token("OWNER"))).andReturn().getResponse().getStatus();
            if (ownerStatus == 401 || ownerStatus == 403) {
                throw new AssertionError(path + " 사장 GET이 보안에서 막혔다: " + ownerStatus);
            }
        }
    }
}
