package com.wanted.chagok.global.config;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wanted.chagok.global.auth.TestAccountStatusConfig;
import com.wanted.chagok.global.auth.TestJwts;
import com.wanted.chagok.global.error.GlobalExceptionHandler;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * API 문서 경로의 보안 (개선 스터디 2회차 영역 6, L3 권한). 문서 내용 자체가 아니라 "켜고 끌 때 무엇이 열리고 무엇이 그대로 막히는가"를 본다.
 * 문서 경로와 보호된 API 자리에 작은 대역 컨트롤러를 둬서, 보안 체인을 지나면 200 본문 {@code probe}가 나온다.
 */
class ApiDocsSecurityTest {

    static final String SECRET = "test-secret-test-secret-test-secret-0123456789";

    @TestConfiguration
    @RestController
    static class Probe {

        @GetMapping({"/v3/api-docs", "/swagger-ui/index.html"})
        String docs() {
            return "probe";
        }

        @GetMapping("/api/probe-owner-only-not-mapped-in-security")
        String api() {
            return "probe";
        }
    }

    private static String mechanicToken() {
        return "Bearer " + TestJwts.sign(SECRET, TestJwts.staff(8, 1, "MECHANIC", Instant.now().plusSeconds(3_600)));
    }

    @Nested
    @WebMvcTest(Probe.class)
    @Import({SecurityConfig.class, TestAccountStatusConfig.class, ClockConfig.class, JacksonConfig.class, GlobalExceptionHandler.class,
        ApiDocsSecurityTest.Probe.class})
    @TestPropertySource(properties = {"chagok.jwt.secret=" + SECRET, "springdoc.api-docs.enabled=false"})
    @DisplayName("기본(꺼짐)")
    class Disabled {

        @Autowired
        MockMvc mvc;

        @Test
        @DisplayName("문서 경로는 기존 규칙(anyRequest denyAll)대로 막힌다 — 토큰 없으면 401")
        void docsBlocked() throws Exception {
            mvc.perform(get("/v3/api-docs")).andExpect(status().isUnauthorized());
            mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("토큰이 있어도 문서 경로는 403")
        void docsForbiddenWithToken() throws Exception {
            mvc.perform(get("/v3/api-docs").header("Authorization", mechanicToken())).andExpect(status().isForbidden());
        }
    }

    @Nested
    @WebMvcTest(Probe.class)
    @Import({SecurityConfig.class, ApiDocsConfig.class, TestAccountStatusConfig.class, ClockConfig.class, JacksonConfig.class,
        GlobalExceptionHandler.class, ApiDocsSecurityTest.Probe.class})
    @TestPropertySource(properties = {"chagok.jwt.secret=" + SECRET, "springdoc.api-docs.enabled=true"})
    @DisplayName("켬(CHAGOK_API_DOCS_ENABLED=true)")
    class Enabled {

        @Autowired
        MockMvc mvc;

        @Test
        @DisplayName("문서 경로만 토큰 없이 열리고, 같은 출처만 허용하는 CSP가 붙는다")
        void docsOpen() throws Exception {
            mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(content().string("probe"))
                .andExpect(header().string("Content-Security-Policy", ApiDocsConfig.DOCS_CSP));
            mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk());
        }

        @Test
        @DisplayName("/api/** 는 그대로 — 토큰 없으면 401 (문서를 켜도 API 권한은 바뀌지 않는다)")
        void apiStillProtected() throws Exception {
            mvc.perform(get("/api/probe-owner-only-not-mapped-in-security")).andExpect(status().isUnauthorized());
            mvc.perform(get("/api/probe-owner-only-not-mapped-in-security").header("Authorization", mechanicToken()))
                .andExpect(status().isOk());
        }

        @Test
        @DisplayName("문서와 비슷한 다른 경로는 열리지 않는다")
        void lookalikeBlocked() throws Exception {
            mvc.perform(get("/v3/api-docs-extra")).andExpect(status().isUnauthorized());
            mvc.perform(get("/swagger-ui.htmlx")).andExpect(status().isUnauthorized());
        }
    }
}
