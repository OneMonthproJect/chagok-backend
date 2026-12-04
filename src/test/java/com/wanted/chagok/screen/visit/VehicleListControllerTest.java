package com.wanted.chagok.screen.visit;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wanted.chagok.global.auth.TestAccountStatusConfig;
import com.wanted.chagok.global.auth.TestJwts;
import com.wanted.chagok.global.config.ClockConfig;
import com.wanted.chagok.global.config.JacksonConfig;
import com.wanted.chagok.global.config.SecurityConfig;
import com.wanted.chagok.global.error.GlobalExceptionHandler;
import com.wanted.chagok.global.web.PageLimit;
import com.wanted.chagok.global.web.SortSpec;
import com.wanted.chagok.screen.visit.controller.VehicleListController;
import com.wanted.chagok.screen.visit.dto.VehicleListResponse;
import com.wanted.chagok.screen.visit.service.VehicleListService;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 차량 목록 {@code GET /api/vehicles} (P2-E5 S-05 「차량」 보기, API 74, chagok-docs#335 규약 3장). 실제 보안 규칙·검증·전역 처리기를 거친
 * 요청/응답 모양이고 Service는 목이다. 검색·정렬 규칙은 {@code VehicleListServiceTest}.
 */
@WebMvcTest(VehicleListController.class)
@Import({SecurityConfig.class, TestAccountStatusConfig.class, ClockConfig.class, JacksonConfig.class, GlobalExceptionHandler.class})
@TestPropertySource(properties = "chagok.jwt.secret=" + VehicleListControllerTest.SECRET)
class VehicleListControllerTest {

    static final String SECRET = "test-secret-test-secret-test-secret-0123456789";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private VehicleListService service;

    private String token(long shopId, String role) {
        return "Bearer " + TestJwts.sign(SECRET, TestJwts.staff(7, shopId, role, Instant.now().plusSeconds(3_600)));
    }

    private static VehicleListResponse empty() {
        return new VehicleListResponse(List.of(), 0, 20, 0, 0, 0);
    }

    @Test
    @DisplayName("정비사 토큰: 토큰의 shopId로 조회하고 규약 모양(마스킹 phone·customerStatus·lastVisitDate·visitCount·nextDueDate·totalAll)으로 응답")
    void list_shape() throws Exception {
        when(service.list(eq(1L), eq("쏘나타"), any(PageLimit.class), eq(false), any(SortSpec.class))).thenReturn(
            new VehicleListResponse(List.of(
                new VehicleListResponse.Item(11, "12가0001", "쏘나타", 2018, 81000, true, 1, "김민수",
                    com.wanted.chagok.domain.customer.api.CustomerStatus.ACTIVE, "010-****-0001",
                    LocalDate.of(2026, 5, 20), 2, LocalDate.of(2026, 12, 20)),
                new VehicleListResponse.Item(12, "34나0002", "쏘나타", null, null, false, 2, "이영희",
                    com.wanted.chagok.domain.customer.api.CustomerStatus.ACTIVE, "010-****-0002",
                    null, 0, null)),
                0, 20, 2, 1, 9));

        mvc.perform(get("/api/vehicles").param("q", "쏘나타").header("Authorization", token(1, "MECHANIC")))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.data.items[0].vehicleId").value(11))
            .andExpect(jsonPath("$.data.items[0].plateNumber").value("12가0001"))
            .andExpect(jsonPath("$.data.items[0].model").value("쏘나타"))
            .andExpect(jsonPath("$.data.items[0].modelYear").value(2018))
            .andExpect(jsonPath("$.data.items[0].latestMileage").value(81000))
            .andExpect(jsonPath("$.data.items[0].active").value(true))
            .andExpect(jsonPath("$.data.items[0].customerId").value(1))
            .andExpect(jsonPath("$.data.items[0].customerName").value("김민수"))
            .andExpect(jsonPath("$.data.items[0].phone").value("010-****-0001"))
            .andExpect(jsonPath("$.data.items[0].lastVisitDate").value("2026-05-20"))
            .andExpect(jsonPath("$.data.items[0].customerStatus").value("ACTIVE"))
            .andExpect(jsonPath("$.data.items[0].visitCount").value(2))
            .andExpect(jsonPath("$.data.items[0].nextDueDate").value("2026-12-20"))
            .andExpect(jsonPath("$.data.items[1].modelYear").isEmpty())
            .andExpect(jsonPath("$.data.items[1].lastVisitDate").isEmpty())
            .andExpect(jsonPath("$.data.items[1].nextDueDate").isEmpty())
            .andExpect(jsonPath("$.data.items[1].active").value(false))
            .andExpect(jsonPath("$.data.totalElements").value(2))
            .andExpect(jsonPath("$.data.totalAll").value(9));
    }

    @Test
    @DisplayName("X8 쿼리 shopId는 무시, includeInactive·sort를 서비스로 넘긴다")
    void list_params() throws Exception {
        when(service.list(anyLong(), any(), any(PageLimit.class), eq(true), any(SortSpec.class))).thenReturn(empty());

        mvc.perform(get("/api/vehicles").param("shopId", "2").param("includeInactive", "true")
                .param("sort", "nextDueDate").header("Authorization", token(1, "OWNER")))
            .andExpect(status().isOk());

        verify(service).list(eq(1L), any(), any(PageLimit.class), eq(true),
            eq(new SortSpec("nextDueDate", SortSpec.Direction.ASC)));
    }

    @Test
    @DisplayName("허용 밖 sort·51자 q·음수 page는 400 INVALID_INPUT(그 파라미터 이름)이고 서비스를 부르지 않는다")
    void list_badInput() throws Exception {
        for (String bad : new String[] {"lastMaintenanceDate", "phone", "plateNumber,up"}) {
            mvc.perform(get("/api/vehicles").param("sort", bad).header("Authorization", token(1, "OWNER")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("sort"));
        }
        mvc.perform(get("/api/vehicles").param("q", "가".repeat(51)).header("Authorization", token(1, "OWNER")))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("q"));
        mvc.perform(get("/api/vehicles").param("page", "-1").header("Authorization", token(1, "OWNER")))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("page"));

        verify(service, times(0)).list(anyLong(), any(), any(PageLimit.class), any(Boolean.class), any(SortSpec.class));
    }

    @Test
    @DisplayName("토큰 없음 401, 서비스 관리자 토큰 403 (X9·X10)")
    void list_authRules() throws Exception {
        mvc.perform(get("/api/vehicles")).andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.error.code").value("AUTH_REQUIRED"));
        String admin = "Bearer " + TestJwts.sign(SECRET, TestJwts.admin(1, Instant.now().plusSeconds(3_600)));
        mvc.perform(get("/api/vehicles").header("Authorization", admin)).andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
    }
}
