package com.wanted.chagok.screen.lifecycle;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wanted.chagok.global.auth.TestAccountStatusConfig;
import com.wanted.chagok.global.auth.TestJwts;
import com.wanted.chagok.global.config.ClockConfig;
import com.wanted.chagok.global.config.JacksonConfig;
import com.wanted.chagok.global.config.SecurityConfig;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.global.error.GlobalExceptionHandler;
import com.wanted.chagok.screen.lifecycle.controller.StaffLifecycleController;
import com.wanted.chagok.screen.lifecycle.dto.StaffDeactivateResponse;
import com.wanted.chagok.screen.lifecycle.service.StaffLifecycleService;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** API 50의 요청/응답 모양과 역할 규칙 (08 50, X15·X16). 실제 보안 규칙·전역 처리기를 거치고 Service는 목이다. */
@WebMvcTest(StaffLifecycleController.class)
@Import({SecurityConfig.class, TestAccountStatusConfig.class, ClockConfig.class, JacksonConfig.class, GlobalExceptionHandler.class})
@TestPropertySource(properties = "chagok.jwt.secret=" + StaffLifecycleControllerTest.SECRET)
class StaffLifecycleControllerTest {

    static final String SECRET = "test-secret-test-secret-test-secret-0123456789";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private StaffLifecycleService service;

    private String staffToken(String role) {
        return "Bearer " + TestJwts.sign(SECRET, TestJwts.staff(1, 1, role, Instant.now().plusSeconds(3_600)));
    }

    @Test
    @DisplayName("50: 사장은 비활성화하고 { staffId, active: false }를 받는다 — 정비소는 토큰의 값")
    void owner() throws Exception {
        when(service.deactivate(1L, 2L)).thenReturn(new StaffDeactivateResponse(2, false));

        mvc.perform(post("/api/staff/2/deactivate").header("Authorization", staffToken("OWNER")))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.data.staffId").value(2))
            .andExpect(jsonPath("$.data.active").value(false));
        verify(service).deactivate(1L, 2L);
    }

    @Test
    @DisplayName("50: 정비사 토큰 403 FORBIDDEN, 토큰 없음 401, 서비스 관리자 토큰 403 (X16) — 서비스는 부르지 않는다")
    void roles() throws Exception {
        mvc.perform(post("/api/staff/2/deactivate").header("Authorization", staffToken("MECHANIC")))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
        mvc.perform(post("/api/staff/2/deactivate")).andExpect(status().isUnauthorized());
        String admin = "Bearer " + TestJwts.sign(SECRET, TestJwts.admin(1, Instant.now().plusSeconds(3_600)));
        mvc.perform(post("/api/staff/2/deactivate").header("Authorization", admin)).andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    @Test
    @DisplayName("50: 담당 유효 예약이 있으면 409 HAS_ACTIVE_RESERVATION + details.reservationId")
    void activeReservation() throws Exception {
        when(service.deactivate(1L, 2L))
            .thenThrow(new BusinessException(ErrorCode.HAS_ACTIVE_RESERVATION, Map.of("reservationId", 77L)));

        mvc.perform(post("/api/staff/2/deactivate").header("Authorization", staffToken("OWNER")))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("HAS_ACTIVE_RESERVATION"))
            .andExpect(jsonPath("$.error.details.reservationId").value(77));
    }

    @Test
    @DisplayName("50: 없는 계정·남의 정비소 404, 사장 계정 400(fieldErrors staffId), 숫자가 아닌 경로 400")
    void notFoundAndOwnerTarget() throws Exception {
        when(service.deactivate(1L, 9L)).thenThrow(new BusinessException(ErrorCode.NOT_FOUND));
        when(service.deactivate(1L, 1L)).thenThrow(BusinessException.invalidField("staffId", "사장 계정은 비활성화할 수 없습니다."));

        mvc.perform(post("/api/staff/9/deactivate").header("Authorization", staffToken("OWNER")))
            .andExpect(status().isNotFound());
        mvc.perform(post("/api/staff/1/deactivate").header("Authorization", staffToken("OWNER")))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("staffId"));
        mvc.perform(post("/api/staff/abc/deactivate").header("Authorization", staffToken("OWNER")))
            .andExpect(status().isBadRequest());
    }
}
