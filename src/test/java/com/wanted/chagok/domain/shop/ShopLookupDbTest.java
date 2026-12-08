package com.wanted.chagok.domain.shop;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.UUID;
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
 * API 59·60 (chagok-docs#317 02-2)을 실제 보안 필터·앱 전체로 본다: 인증키가 비어 있어도 앱이 뜨고, 서비스 관리자 토큰이면 외부를 부르지
 * 않고 200 {@code UNAVAILABLE}로 답한다. 기본 프로필이라 시드 번호도 시연용 예외가 아니다(#277 안전장치 8). 개발 PC의 환경변수 키가
 * 시험에 쓰이지 않게 키를 빈 값으로 덮는다. 거부(401·403)는 EndpointGuardTest.
 */
@Tag("db")
@SpringBootTest(properties = {"chagok.public-data.juso.api-key=", "chagok.public-data.nts.service-key="})
@AutoConfigureMockMvc
@Transactional
class ShopLookupDbTest {

    private static final String TEMP = "Temp#1234";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PasswordEncoder encoder;

    private String adminToken() throws Exception {
        String adminLogin = "adm_" + UUID.randomUUID().toString().substring(0, 8);
        jdbc.update("INSERT INTO platform_admin (login_id, password_hash, name, created_at) VALUES (?, ?, ?, ?)",
            adminLogin, encoder.encode(TEMP), "관리자", LocalDateTime.now());
        String body = mvc.perform(post("/api/admin/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"loginId\":\"" + adminLogin + "\",\"password\":\"" + TEMP + "\"}"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return "Bearer " + JsonPath.<String>read(body, "$.data.accessToken");
    }

    @Test
    @DisplayName("키 없음: 59는 200 UNAVAILABLE·빈 목록, 60은 시드 번호도 200 UNAVAILABLE(기본 프로필은 시연용 예외 없음)")
    void keyMissingIsUnavailable() throws Exception {
        String admin = adminToken();

        mvc.perform(get("/api/admin/address-search").param("keyword", "세종대로").header("Authorization", admin))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status").value("UNAVAILABLE"))
            .andExpect(jsonPath("$.data.items").isEmpty())
            .andExpect(jsonPath("$.data.totalElements").value(0));

        mvc.perform(post("/api/admin/business-status").header("Authorization", admin)
                .contentType(MediaType.APPLICATION_JSON).content("{\"brn\":\"000-00-00001\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.brn").value("0000000001"))
            .andExpect(jsonPath("$.data.status").value("UNAVAILABLE"))
            .andExpect(jsonPath("$.data.checkedAt").isNotEmpty());
    }

    @Test
    @DisplayName("형식 오류는 보안 필터를 지나 400 INVALID_INPUT(keyword·brn)")
    void validationThroughSecurity() throws Exception {
        String admin = adminToken();

        mvc.perform(get("/api/admin/address-search").param("keyword", "가").header("Authorization", admin))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("keyword"));
        mvc.perform(post("/api/admin/business-status").header("Authorization", admin)
                .contentType(MediaType.APPLICATION_JSON).content("{\"brn\":\"12\"}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("brn"));
    }
}
