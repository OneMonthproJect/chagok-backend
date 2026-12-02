package com.wanted.chagok.domain.account;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wanted.chagok.domain.account.controller.AccountController;
import com.wanted.chagok.domain.account.dto.TermsAgreementResponse;
import com.wanted.chagok.domain.account.service.AccountService;
import com.wanted.chagok.global.auth.TestAccountStatusConfig;
import com.wanted.chagok.global.auth.TestJwts;
import com.wanted.chagok.global.config.ClockConfig;
import com.wanted.chagok.global.config.JacksonConfig;
import com.wanted.chagok.global.config.SecurityConfig;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.global.error.GlobalExceptionHandler;
import java.time.Instant;
import java.time.LocalDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** API 24·52·35의 요청/응답 모양과 역할 규칙 (08 8.1). 실제 보안 규칙·전역 처리기를 거치고 Service는 목이다. */
@WebMvcTest(AccountController.class)
@Import({SecurityConfig.class, TestAccountStatusConfig.class, ClockConfig.class, JacksonConfig.class, GlobalExceptionHandler.class})
@TestPropertySource(properties = "chagok.jwt.secret=" + AccountControllerTest.SECRET)
class AccountControllerTest {

    static final String SECRET = "test-secret-test-secret-test-secret-0123456789";
    private static final String PASSWORD_BODY = "{\"currentPassword\":\"Temp#1234\",\"newPassword\":\"NewPass#99\"}";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private AccountService accountService;

    private String staffToken(String role) {
        return "Bearer " + TestJwts.sign(SECRET, TestJwts.staff(7, 1, role, Instant.now().plusSeconds(3_600)));
    }

    private String adminToken() {
        return "Bearer " + TestJwts.sign(SECRET, TestJwts.admin(1, Instant.now().plusSeconds(3_600)));
    }

    @Test
    @DisplayName("24: 사장·정비사 모두 부를 수 있고 data는 null")
    void changePassword_bothRoles() throws Exception {
        for (String role : new String[] {"OWNER", "MECHANIC"}) {
            mvc.perform(post("/api/me/password").header("Authorization", staffToken(role))
                    .contentType(MediaType.APPLICATION_JSON).content(PASSWORD_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data").isEmpty());
        }
    }

    @Test
    @DisplayName("24: 새 비밀번호가 규칙을 어기면 400 + fieldErrors, 값은 응답에 없다")
    void changePassword_invalidNewPassword() throws Exception {
        mvc.perform(post("/api/me/password").header("Authorization", staffToken("OWNER"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"Temp#1234\",\"newPassword\":\"short\"}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("newPassword"))
            // 08 8.1: 비밀번호 규칙 위반의 reason은 24·26·32·35·51 공통으로 이 문구 하나(09 S-01과 같음, chagok-docs#288)
            .andExpect(jsonPath("$.error.fieldErrors[0].reason").value("영문·숫자·특수문자를 모두 포함하여 8~20자로 입력해 주세요."))
            .andExpect(content().string(not(containsString("short"))));
        verifyNoInteractions(accountService);
    }

    @Test
    @DisplayName("24: 현재 비밀번호 누락은 400, 토큰 없음은 401, 서비스 관리자 토큰은 403")
    void changePassword_authAndRequired() throws Exception {
        mvc.perform(post("/api/me/password").header("Authorization", staffToken("OWNER"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"newPassword\":\"NewPass#99\"}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("currentPassword"));
        mvc.perform(post("/api/me/password").contentType(MediaType.APPLICATION_JSON).content(PASSWORD_BODY))
            .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/me/password").header("Authorization", adminToken())
                .contentType(MediaType.APPLICATION_JSON).content(PASSWORD_BODY))
            .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("52: 사장은 동의 기록을 08 모양으로 받는다")
    void agreeTerms_owner() throws Exception {
        when(accountService.agreeTerms(any(), any()))
            .thenReturn(new TermsAgreementResponse(1, "2026-11-23", LocalDateTime.of(2026, 11, 30, 10, 0)));

        mvc.perform(post("/api/me/terms-agreement").header("Authorization", staffToken("OWNER"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"termsVersion\":\"2026-11-23\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.shopId").value(1))
            .andExpect(jsonPath("$.data.termsVersion").value("2026-11-23"))
            .andExpect(jsonPath("$.data.acceptedAt").value("2026-11-30T10:00:00"));
    }

    @Test
    @DisplayName("52: 정비사는 403 FORBIDDEN, 버전 누락은 400, 관리자 토큰은 403")
    void agreeTerms_roleAndValidation() throws Exception {
        mvc.perform(post("/api/me/terms-agreement").header("Authorization", staffToken("MECHANIC"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"termsVersion\":\"2026-11-23\"}"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
        mvc.perform(post("/api/me/terms-agreement").header("Authorization", staffToken("OWNER"))
                .contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("termsVersion"));
        mvc.perform(post("/api/me/terms-agreement").header("Authorization", adminToken())
                .contentType(MediaType.APPLICATION_JSON).content("{\"termsVersion\":\"2026-11-23\"}"))
            .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("35: 서비스 관리자만 부를 수 있고 경로의 shopId를 넘긴다")
    void resetOwnerPassword_adminOnly() throws Exception {
        String body = "{\"temporaryPassword\":\"Temp#5678\"}";
        mvc.perform(post("/api/admin/shops/2/owner-password-reset").header("Authorization", adminToken())
                .contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data").isEmpty());
        verify(accountService).resetOwnerPassword(eq(2L), any());

        for (String role : new String[] {"OWNER", "MECHANIC"}) {
            mvc.perform(post("/api/admin/shops/2/owner-password-reset").header("Authorization", staffToken(role))
                    .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        }
        mvc.perform(post("/api/admin/shops/2/owner-password-reset").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("35: 임시 비밀번호 규칙 위반 400, 없는 정비소 404")
    void resetOwnerPassword_validationAndNotFound() throws Exception {
        mvc.perform(post("/api/admin/shops/2/owner-password-reset").header("Authorization", adminToken())
                .contentType(MediaType.APPLICATION_JSON).content("{\"temporaryPassword\":\"abcdefgh\"}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("temporaryPassword"));

        doThrow(new BusinessException(ErrorCode.NOT_FOUND)).when(accountService).resetOwnerPassword(eq(99L), any());
        mvc.perform(post("/api/admin/shops/99/owner-password-reset").header("Authorization", adminToken())
                .contentType(MediaType.APPLICATION_JSON).content("{\"temporaryPassword\":\"Temp#5678\"}"))
            .andExpect(status().isNotFound());
    }
}
