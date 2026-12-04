package com.wanted.chagok.global;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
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

/**
 * 운영처럼 HSTS를 켜고 CORS 허용 출처를 넣었을 때 (08 0.1, D-97). 값은 {@code application-prod.yaml}·환경변수
 * {@code CHAGOK_CORS_ALLOWED_ORIGINS}와 같은 키다.
 */
@WebMvcTest(AuthController.class)
@Import({SecurityConfig.class, TestAccountStatusConfig.class, ClockConfig.class})
class SecurityHeadersProdTest {

    private static final String SECRET = TestJwts.randomSecret();
    private static final String ALLOWED = "https://chagok.example";
    private static final String LOGIN_JSON = "{\"loginId\":\"owner_a\",\"password\":\"1234\"}";

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("chagok.jwt.secret", () -> SECRET);
        registry.add("chagok.security.hsts-enabled", () -> "true");
        registry.add("chagok.cors.allowed-origins", () -> " " + ALLOWED + " , ");
    }

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private AuthService authService;

    @Test
    @DisplayName("HSTS를 켜면 HTTPS 요청에만 max-age=31536000(하위 도메인 없음), HTTP 요청에는 보내지 않는다")
    void hstsOnlyOverHttps() throws Exception {
        when(authService.login(any(), any())).thenThrow(new BusinessException(ErrorCode.LOGIN_FAILED));

        mvc.perform(post("/api/auth/login").secure(true).contentType(MediaType.APPLICATION_JSON).content(LOGIN_JSON))
            .andExpect(header().string("Strict-Transport-Security", "max-age=31536000"));
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(LOGIN_JSON))
            .andExpect(header().doesNotExist("Strict-Transport-Security"));
    }

    @Test
    @DisplayName("허용 출처의 429 응답은 Retry-After를 화면이 읽을 수 있게 노출한다 (Access-Control-Expose-Headers)")
    void retryAfterIsExposedToAllowedOrigin() throws Exception {
        when(authService.login(any(), any())).thenThrow(new TooManyRequestsException(ErrorCode.LOGIN_TOO_MANY_ATTEMPTS, 300));

        mvc.perform(post("/api/auth/login").header(HttpHeaders.ORIGIN, ALLOWED).contentType(MediaType.APPLICATION_JSON).content(LOGIN_JSON))
            .andExpect(status().isTooManyRequests())
            .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, ALLOWED))
            .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, HttpHeaders.RETRY_AFTER))
            .andExpect(header().string(HttpHeaders.RETRY_AFTER, "300"));
    }

    @Test
    @DisplayName("허용 출처의 사전 요청은 허용 메서드·헤더를 돌려주고 자격 정보는 허용하지 않는다")
    void allowedOriginPreflight() throws Exception {
        mvc.perform(options("/api/customers").header(HttpHeaders.ORIGIN, ALLOWED)
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "PATCH")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "Authorization, Content-Type"))
            .andExpect(status().isOk())
            .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, ALLOWED))
            .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS, "GET,POST,PUT,PATCH,DELETE"))
            .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS));
    }

    @Test
    @DisplayName("PUT 사전 요청도 허용 출처에는 통과한다 — API 63 문자 템플릿 저장이 앱 최초의 PUT (P2-A2, 08 0.1)")
    void putPreflightAllowedForAllowedOrigin() throws Exception {
        mvc.perform(options("/api/message-templates/CYCLE").header(HttpHeaders.ORIGIN, ALLOWED)
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "PUT")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "Authorization, Content-Type"))
            .andExpect(status().isOk())
            .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, ALLOWED));
    }

    @Test
    @DisplayName("PUT 사전 요청도 허용하지 않은 출처에는 403")
    void putPreflightRejectedForOtherOrigin() throws Exception {
        mvc.perform(options("/api/message-templates/CYCLE").header(HttpHeaders.ORIGIN, "https://evil.example")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "PUT"))
            .andExpect(status().isForbidden())
            .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }

    @Test
    @DisplayName("허용하지 않은 출처의 사전 요청은 403, 허용 헤더 없음, 본문은 공통 JSON이 아닌 Spring CORS 문구 (08 0.1에 명시, #215 PM 리뷰)")
    void otherOriginRejected() throws Exception {
        mvc.perform(options("/api/customers").header(HttpHeaders.ORIGIN, "https://evil.example")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
            .andExpect(status().isForbidden())
            .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN))
            .andExpect(content().string("Invalid CORS request"));
    }

    @Test
    @DisplayName("허용하지 않은 출처의 실제 요청(POST)도 403, 허용 헤더 없음, 로그인 처리까지 가지 않는다 (#215 PM 리뷰 nit)")
    void otherOriginActualRequestRejected() throws Exception {
        mvc.perform(post("/api/auth/login").header(HttpHeaders.ORIGIN, "https://evil.example")
                .contentType(MediaType.APPLICATION_JSON).content(LOGIN_JSON))
            .andExpect(status().isForbidden())
            .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN))
            .andExpect(content().string("Invalid CORS request"));
        verify(authService, never()).login(any(), any());
    }

    @Test
    @DisplayName("허용하지 않은 메서드(TRACE·HEAD)의 사전 요청은 403")
    void disallowedMethodRejected() throws Exception {
        for (String method : new String[] {"TRACE", "HEAD"}) {
            mvc.perform(options("/api/customers").header(HttpHeaders.ORIGIN, ALLOWED)
                    .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, method))
                .andExpect(status().isForbidden());
        }
    }
}
