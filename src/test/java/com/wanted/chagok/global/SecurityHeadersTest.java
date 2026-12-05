package com.wanted.chagok.global;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wanted.chagok.domain.account.controller.AuthController;
import com.wanted.chagok.domain.account.service.AuthService;
import com.wanted.chagok.global.auth.TestAccountStatusConfig;
import com.wanted.chagok.global.auth.TestJwts;
import com.wanted.chagok.global.config.ClockConfig;
import com.wanted.chagok.global.config.SecurityConfig;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.global.error.TooManyRequestsException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * 응답 보안 헤더·요청 본문 상한·429 응답을 <b>실제 {@link SecurityConfig} 보안 필터와 {@code RequestBodyLimitFilter}</b>로 본다
 * (08 0.1·0.3, D-97). 기본 설정(HSTS 끔, CORS 끔, 본문 1MB). HSTS·CORS를 켠 경우는 {@link SecurityHeadersProdTest}.
 */
@WebMvcTest(AuthController.class)
@Import({SecurityConfig.class, TestAccountStatusConfig.class, ClockConfig.class})
class SecurityHeadersTest {

    private static final String SECRET = TestJwts.randomSecret();
    private static final String LOGIN_JSON = "{\"loginId\":\"owner_a\",\"password\":\"1234\"}";

    @DynamicPropertySource
    static void jwtSecret(DynamicPropertyRegistry registry) {
        registry.add("chagok.jwt.secret", () -> SECRET);
    }

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private AuthService authService;

    @Test
    @DisplayName("모든 API 응답에 기본 헤더(nosniff·frame DENY·no-store)와 CSP·Referrer-Policy·Permissions-Policy (08 0.1)")
    void securityHeadersOnApiResponse() throws Exception {
        when(authService.login(any(), any())).thenThrow(new BusinessException(ErrorCode.LOGIN_FAILED));

        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(LOGIN_JSON))
            .andExpect(status().isUnauthorized())
            .andExpect(header().string("X-Content-Type-Options", "nosniff"))
            .andExpect(header().string("X-Frame-Options", "DENY"))
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-cache, no-store, max-age=0, must-revalidate"))
            .andExpect(header().string("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'"))
            .andExpect(header().string("Referrer-Policy", "no-referrer"))
            .andExpect(header().string("Permissions-Policy", "camera=(), microphone=(), geolocation=()"));
    }

    @Test
    @DisplayName("보안 필터가 막은 401(토큰 없음)에도 같은 헤더가 붙는다")
    void securityHeadersOnFilterError() throws Exception {
        mvc.perform(post("/api/customers").contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isUnauthorized())
            .andExpect(header().string("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'"))
            .andExpect(header().string("Referrer-Policy", "no-referrer"));
    }

    @Test
    @DisplayName("HSTS는 기본 설정에서 HTTPS 요청이어도 보내지 않는다 (운영 프로필만)")
    void noHstsByDefault() throws Exception {
        when(authService.login(any(), any())).thenThrow(new BusinessException(ErrorCode.LOGIN_FAILED));

        mvc.perform(post("/api/auth/login").secure(true).contentType(MediaType.APPLICATION_JSON).content(LOGIN_JSON))
            .andExpect(header().doesNotExist("Strict-Transport-Security"));
    }

    @Test
    @DisplayName("CORS는 기본으로 켜지 않는다: 다른 출처에 Access-Control-Allow-Origin을 주지 않는다")
    void noCorsByDefault() throws Exception {
        when(authService.login(any(), any())).thenThrow(new BusinessException(ErrorCode.LOGIN_FAILED));

        mvc.perform(post("/api/auth/login").header(HttpHeaders.ORIGIN, "http://evil.example")
                .contentType(MediaType.APPLICATION_JSON).content(LOGIN_JSON))
            .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }

    @Test
    @DisplayName("429 LOGIN_TOO_MANY_ATTEMPTS: Retry-After(초)와 08 0.2 공통 오류 모양, 보안 헤더도 붙는다")
    void tooManyAttemptsShape() throws Exception {
        when(authService.login(any(), any())).thenThrow(new TooManyRequestsException(ErrorCode.LOGIN_TOO_MANY_ATTEMPTS, 300));

        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(LOGIN_JSON))
            .andExpect(status().isTooManyRequests())
            .andExpect(header().string(HttpHeaders.RETRY_AFTER, "300"))
            .andExpect(header().string("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'"))
            .andExpect(jsonPath("$.success").value(false))
            .andExpect(jsonPath("$.data").isEmpty())
            .andExpect(jsonPath("$.error.code").value("LOGIN_TOO_MANY_ATTEMPTS"))
            .andExpect(jsonPath("$.error.message").value("로그인 시도가 너무 많습니다. 잠시 뒤 다시 시도해 주세요."))
            .andExpect(jsonPath("$.error.fieldErrors").isEmpty())
            .andExpect(jsonPath("$.error.details").isEmpty());
    }

    @Test
    @DisplayName("요청 본문 1MB 초과는 본문을 읽지 않고 400 INVALID_INPUT(fieldErrors 빈 배열), 서비스까지 가지 않고, 이 400에도 보안 헤더 (08 0.1)")
    void bodyOverLimitIsRejected() throws Exception {
        byte[] body = new byte[1_048_577];
        Arrays.fill(body, (byte) ' ');

        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
            .andExpect(jsonPath("$.error.fieldErrors").isEmpty())
            .andExpect(header().string("X-Content-Type-Options", "nosniff"))
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-cache, no-store, max-age=0, must-revalidate"))
            .andExpect(header().string("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'"))
            .andExpect(header().string("Referrer-Policy", "no-referrer"));
        verify(authService, never()).login(any(), any());
    }

    @Test
    @DisplayName("토큰이 필요한 경로의 1MB 초과 요청은 보안 필터가 먼저 401 (본문은 읽지 않음)")
    void bodyOverLimitWithoutTokenIsUnauthorizedFirst() throws Exception {
        byte[] body = new byte[1_048_577];
        Arrays.fill(body, (byte) ' ');

        mvc.perform(post("/api/customers").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.error.code").value("AUTH_REQUIRED"));
    }

    @Test
    @DisplayName("요청 본문이 딱 1MB면 상한에 걸리지 않는다(형식 검증까지 간다)")
    void bodyAtLimitPasses() throws Exception {
        String json = LOGIN_JSON;
        byte[] padded = new byte[1_048_576];
        Arrays.fill(padded, (byte) ' ');
        byte[] jsonBytes = json.getBytes(StandardCharsets.UTF_8);
        System.arraycopy(jsonBytes, 0, padded, 0, jsonBytes.length);
        when(authService.login(any(), any())).thenThrow(new BusinessException(ErrorCode.LOGIN_FAILED));

        MvcResult result = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(padded)).andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    @DisplayName("로그인 시도 제한의 IP는 연결 주소다 — X-Forwarded-For·Forwarded 헤더 값은 넘기지 않는다 (08 0.1 ②)")
    void clientIpIgnoresForwardedHeaders() throws Exception {
        when(authService.login(any(), any())).thenThrow(new BusinessException(ErrorCode.LOGIN_FAILED));

        mvc.perform(post("/api/auth/login").with(request -> {
                request.setRemoteAddr("10.0.0.1");
                return request;
            }).header("X-Forwarded-For", "1.2.3.4").header("Forwarded", "for=5.6.7.8")
            .contentType(MediaType.APPLICATION_JSON).content(LOGIN_JSON));

        verify(authService).login(any(), eq("10.0.0.1"));
    }

    @Test
    @DisplayName("CORS를 켜지 않은 상태의 사전 요청(OPTIONS)은 지금처럼 보안 규칙을 탄다(허용 헤더 없음)")
    void preflightWithoutCors() throws Exception {
        mvc.perform(options("/api/customers").header(HttpHeaders.ORIGIN, "http://evil.example")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
            .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }
}
