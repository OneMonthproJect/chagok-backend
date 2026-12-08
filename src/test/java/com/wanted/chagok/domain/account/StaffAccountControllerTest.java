package com.wanted.chagok.domain.account;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wanted.chagok.domain.account.controller.StaffController;
import com.wanted.chagok.domain.account.dto.StaffCreateResponse;
import com.wanted.chagok.domain.account.dto.StaffListItem;
import com.wanted.chagok.domain.account.service.AccountService;
import com.wanted.chagok.domain.account.service.StaffService;
import com.wanted.chagok.global.auth.StaffRole;
import com.wanted.chagok.global.auth.TestAccountStatusConfig;
import com.wanted.chagok.global.auth.TestJwts;
import com.wanted.chagok.global.config.ClockConfig;
import com.wanted.chagok.global.config.JacksonConfig;
import com.wanted.chagok.global.config.SecurityConfig;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.global.error.GlobalExceptionHandler;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** API 25·26·51의 요청/응답 모양, 입력 규칙(L1·L2·L4), 역할 규칙(X16)과 비밀번호 비노출(L16) (08 8.1). 실제 보안 규칙·전역 처리기를 거치고 Service는 목이다. */
@WebMvcTest(StaffController.class)
@Import({SecurityConfig.class, TestAccountStatusConfig.class, ClockConfig.class, JacksonConfig.class, GlobalExceptionHandler.class})
@TestPropertySource(properties = "chagok.jwt.secret=" + StaffAccountControllerTest.SECRET)
class StaffAccountControllerTest {

    static final String SECRET = "test-secret-test-secret-test-secret-0123456789";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private AccountService accountService;

    @MockitoBean
    private StaffService staffService;

    private String staffToken(String role) {
        return "Bearer " + TestJwts.sign(SECRET, TestJwts.staff(1, 7, role, Instant.now().plusSeconds(3_600)));
    }

    private String adminToken() {
        return "Bearer " + TestJwts.sign(SECRET, TestJwts.admin(1, Instant.now().plusSeconds(3_600)));
    }

    private static String createBody(String loginId, String name, String password) {
        return "{\"loginId\":\"" + loginId + "\",\"name\":\"" + name + "\",\"temporaryPassword\":\"" + password + "\"}";
    }

    @Test
    @DisplayName("25: 사장은 { staffId, loginId, name, role } 배열을 받고 조회는 토큰의 shopId로 한다")
    void list() throws Exception {
        when(staffService.findStaff(7L)).thenReturn(List.of(
            new StaffListItem(1, "owner_a", "박사장", StaffRole.OWNER), new StaffListItem(2, "mech_a", "김정비", StaffRole.MECHANIC)));

        mvc.perform(get("/api/staff").param("shopId", "99").header("Authorization", staffToken("OWNER")))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.length()").value(2))
            .andExpect(jsonPath("$.data[0].staffId").value(1))
            .andExpect(jsonPath("$.data[0].loginId").value("owner_a"))
            .andExpect(jsonPath("$.data[1].role").value("MECHANIC"))
            .andExpect(jsonPath("$.data[1].passwordHash").doesNotExist());
        verify(staffService).findStaff(7L);
    }

    @Test
    @DisplayName("25·26·51: 정비사 토큰 403 FORBIDDEN, 서비스 관리자 토큰 403(X16), 토큰 없음 401 — 서비스는 부르지 않는다")
    void roles() throws Exception {
        String body = createBody("mech_kim01", "이정비", "Temp#1234");
        String reset = "{\"temporaryPassword\":\"Temp#1234\"}";
        for (String token : new String[] {staffToken("MECHANIC"), adminToken()}) {
            mvc.perform(get("/api/staff").header("Authorization", token)).andExpect(status().isForbidden());
            mvc.perform(post("/api/staff").header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
            mvc.perform(post("/api/staff/2/password-reset").header("Authorization", token)
                    .contentType(MediaType.APPLICATION_JSON).content(reset))
                .andExpect(status().isForbidden());
        }
        mvc.perform(get("/api/staff")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/staff").contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isUnauthorized());
        verifyNoInteractions(accountService);
        verifyNoInteractions(staffService);
    }

    @Test
    @DisplayName("36은 정비사도 부를 수 있다 — 사장 전용 규칙이 /api/staff/assignees를 막지 않는다")
    void assigneesStaysOpenToMechanic() throws Exception {
        mvc.perform(get("/api/staff/assignees").header("Authorization", staffToken("MECHANIC"))).andExpect(status().isOk());
    }

    @Test
    @DisplayName("26: 사장은 { staffId }를 받는다")
    void create() throws Exception {
        when(accountService.registerMechanic(any(), any())).thenReturn(new StaffCreateResponse(4));

        mvc.perform(post("/api/staff").header("Authorization", staffToken("OWNER")).contentType(MediaType.APPLICATION_JSON)
                .content(createBody("mech_kim01", "이정비", "Temp#1234")))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.staffId").value(4))
            .andExpect(content().string(not(containsString("Temp#1234"))));
    }

    @ParameterizedTest
    @ValueSource(strings = {"abcdef", "a23456789012345678ab", "abc_12", "mech_kim01"})
    @DisplayName("26 L1: 아이디 6자·20자·밑줄·숫자는 통과")
    void loginIdAccepted(String loginId) throws Exception {
        when(accountService.registerMechanic(any(), any())).thenReturn(new StaffCreateResponse(4));
        mvc.perform(post("/api/staff").header("Authorization", staffToken("OWNER")).contentType(MediaType.APPLICATION_JSON)
                .content(createBody(loginId, "이정비", "Temp#1234")))
            .andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(strings = {"abcde", "a234567890123456789ab", "Abcdef1", "1abcdef", "_abcdef", "abc-def", "abc def", "정비사아이디"})
    @DisplayName("26 L2: 아이디 5자·21자·대문자·숫자 시작·밑줄 시작·하이픈·공백·한글은 400 INVALID_INPUT(loginId)")
    void loginIdRejected(String loginId) throws Exception {
        mvc.perform(post("/api/staff").header("Authorization", staffToken("OWNER")).contentType(MediaType.APPLICATION_JSON)
                .content(createBody(loginId, "이정비", "Temp#1234")))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("loginId"));
        verifyNoInteractions(accountService);
    }

    @Test
    @DisplayName("26 L4·L16: 임시 비밀번호가 규칙을 어기면 400(temporaryPassword)이고 값은 응답에 없다. 이름 50자는 통과·51자·빈 값은 400")
    void passwordAndNameRules() throws Exception {
        mvc.perform(post("/api/staff").header("Authorization", staffToken("OWNER")).contentType(MediaType.APPLICATION_JSON)
                .content(createBody("mech_kim01", "이정비", "weakpass")))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("temporaryPassword"))
            .andExpect(content().string(not(containsString("weakpass"))));
        mvc.perform(post("/api/staff").header("Authorization", staffToken("OWNER")).contentType(MediaType.APPLICATION_JSON)
                .content(createBody("mech_kim01", "가".repeat(51), "Temp#1234")))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("name"));
        mvc.perform(post("/api/staff").header("Authorization", staffToken("OWNER")).contentType(MediaType.APPLICATION_JSON)
                .content(createBody("mech_kim01", "", "Temp#1234")))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("name"));
        when(accountService.registerMechanic(any(), any())).thenReturn(new StaffCreateResponse(5));
        mvc.perform(post("/api/staff").header("Authorization", staffToken("OWNER")).contentType(MediaType.APPLICATION_JSON)
                .content(createBody("mech_kim01", "가".repeat(50), "Temp#1234")))
            .andExpect(status().isOk());
    }

    @Test
    @DisplayName("26 L3: 아이디 중복은 409 CONFLICT")
    void duplicate() throws Exception {
        when(accountService.registerMechanic(any(), any())).thenThrow(new BusinessException(ErrorCode.CONFLICT));
        mvc.perform(post("/api/staff").header("Authorization", staffToken("OWNER")).contentType(MediaType.APPLICATION_JSON)
                .content(createBody("mech_kim01", "이정비", "Temp#1234")))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("CONFLICT"));
    }

    @Test
    @DisplayName("51: 사장은 재발급하고 data는 null, 경로의 staffId를 넘긴다. 비밀번호 규칙 위반 400, 없는·남의 정비소 404, 사장 대상 400")
    void resetPassword() throws Exception {
        String reset = "{\"temporaryPassword\":\"Temp#1234\"}";
        mvc.perform(post("/api/staff/2/password-reset").header("Authorization", staffToken("OWNER"))
                .contentType(MediaType.APPLICATION_JSON).content(reset))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data").isEmpty());
        verify(accountService).resetMechanicPassword(any(), eq(2L), any());

        mvc.perform(post("/api/staff/2/password-reset").header("Authorization", staffToken("OWNER"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"temporaryPassword\":\"short\"}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("temporaryPassword"))
            .andExpect(content().string(not(containsString("short"))));

        doThrow(new BusinessException(ErrorCode.NOT_FOUND)).when(accountService).resetMechanicPassword(any(), eq(9L), any());
        doThrow(BusinessException.invalidField("staffId", "사장 계정은 여기서 재발급할 수 없습니다."))
            .when(accountService).resetMechanicPassword(any(), eq(1L), any());
        mvc.perform(post("/api/staff/9/password-reset").header("Authorization", staffToken("OWNER"))
                .contentType(MediaType.APPLICATION_JSON).content(reset))
            .andExpect(status().isNotFound());
        mvc.perform(post("/api/staff/1/password-reset").header("Authorization", staffToken("OWNER"))
                .contentType(MediaType.APPLICATION_JSON).content(reset))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("staffId"));
    }
}
