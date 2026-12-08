package com.wanted.chagok.screen.stats;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wanted.chagok.global.auth.TestJwts;
import com.wanted.chagok.global.config.ClockConfig;
import com.wanted.chagok.global.config.JacksonConfig;
import com.wanted.chagok.global.auth.TestAccountStatusConfig;
import com.wanted.chagok.global.config.ResponseCacheConfig;
import com.wanted.chagok.global.config.SecurityConfig;
import com.wanted.chagok.global.error.GlobalExceptionHandler;
import com.wanted.chagok.screen.stats.controller.CustomerStatsController;
import com.wanted.chagok.screen.stats.dto.CustomerStatsResponse;
import com.wanted.chagok.screen.stats.service.CustomerStatsService;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** API 30 (08 8.2): 실제 보안 규칙·검증·전역 처리기를 거친 요청/응답 모양. Service는 목. 집계 규칙은 {@link CustomerStatsServiceTest}. */
@WebMvcTest(CustomerStatsController.class)
@Import({SecurityConfig.class, TestAccountStatusConfig.class, ClockConfig.class, JacksonConfig.class, GlobalExceptionHandler.class,
    ResponseCacheConfig.class})
@TestPropertySource(properties = {"chagok.jwt.secret=" + CustomerStatsControllerTest.SECRET, "chagok.response-cache.ttl-seconds=0"}) // 캐시는 끈다: 이 시험은 요청·응답 모양만 본다(캐시는 ResponseCacheHttpTest)
class CustomerStatsControllerTest {

    static final String SECRET = "test-secret-test-secret-test-secret-0123456789";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private CustomerStatsService service;

    private String token(long shopId, String role) {
        return "Bearer " + TestJwts.sign(SECRET, TestJwts.staff(7, shopId, role, Instant.now().plusSeconds(3_600)));
    }

    @Test
    @DisplayName("30: 토큰의 shopId와 from·to(날짜)로 조회하고 08 모양으로 응답, 요청의 shopId는 무시 (X8). 정비사도 된다")
    void stats_usesTokenShop() throws Exception {
        when(service.stats(1L, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30)))
            .thenReturn(new CustomerStatsResponse(3, 5));

        mvc.perform(get("/api/stats/customers").param("from", "2026-11-01").param("to", "2026-11-30").param("shopId", "2")
                .header("Authorization", token(1, "MECHANIC")))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.data.newCustomers").value(3))
            .andExpect(jsonPath("$.data.returningCustomers").value(5))
            .andExpect(jsonPath("$.error").isEmpty());
        verify(service).stats(eq(1L), any(), any());
    }

    @Test
    @DisplayName("from·to 누락·형식 오류 → 400 INVALID_INPUT + 그 필드, service 호출 없음")
    void badPeriod() throws Exception {
        mvc.perform(get("/api/stats/customers").param("to", "2026-11-30").header("Authorization", token(1, "OWNER")))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("from"));
        mvc.perform(get("/api/stats/customers").param("from", "2026-11-01").param("to", "11/30")
                .header("Authorization", token(1, "OWNER")))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("to"));
        verifyNoInteractions(service);
    }

    @Test
    @DisplayName("토큰 없음 401 AUTH_REQUIRED, 서비스 관리자 토큰 403 FORBIDDEN (06)")
    void authRules() throws Exception {
        mvc.perform(get("/api/stats/customers").param("from", "2026-11-01").param("to", "2026-11-30"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.error.code").value("AUTH_REQUIRED"));
        String admin = "Bearer " + TestJwts.sign(SECRET, TestJwts.admin(1, Instant.now().plusSeconds(3_600)));
        mvc.perform(get("/api/stats/customers").param("from", "2026-11-01").param("to", "2026-11-30")
                .header("Authorization", admin))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
        verifyNoInteractions(service);
    }
}
