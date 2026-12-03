package com.wanted.chagok.domain.customer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.wanted.chagok.domain.customer.controller.VehicleModelController;
import com.wanted.chagok.domain.customer.dto.VehicleModelListResponse;
import com.wanted.chagok.domain.customer.service.CustomerService;
import com.wanted.chagok.global.auth.CurrentStaff;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.auth.StaffRole;
import com.wanted.chagok.global.error.GlobalExceptionHandler;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

/**
 * API 61 응답 모양 (chagok-docs#317 issuecomment-7364602686): 정비소는 토큰 값만(쿼리 shopId 무시, X8), 응답 키는 정확히
 * items·totalModels / model·vehicleCount·lastRegisteredAt(PM 조건 ③). Service는 가짜, 보안 필터 없음. 401·403은 EndpointGuardTest.
 */
class VehicleModelControllerTest {

    private static final LoginStaff STAFF = new LoginStaff(7L, 3L, StaffRole.MECHANIC);

    private final CustomerService service = mock(CustomerService.class);

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new VehicleModelController(service))
        .setControllerAdvice(new GlobalExceptionHandler())
        .setCustomArgumentResolvers(new HandlerMethodArgumentResolver() {
            @Override
            public boolean supportsParameter(MethodParameter parameter) {
                return parameter.hasParameterAnnotation(CurrentStaff.class);
            }

            @Override
            public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer mavContainer,
                                          NativeWebRequest webRequest, WebDataBinderFactory binderFactory) {
                return STAFF;
            }
        })
        .build();

    @Test
    @DisplayName("61 응답: 키는 items·totalModels, 각 줄은 model·vehicleCount·lastRegisteredAt뿐. 정비소는 토큰(3)이고 쿼리 shopId는 무시")
    void shapeAndKeys() throws Exception {
        when(service.findVehicleModels(3L)).thenReturn(new VehicleModelListResponse(
            List.of(new VehicleModelListResponse.Item("쏘렌토", 3, LocalDateTime.of(2026, 12, 2, 15, 20))), 1));

        String body = mvc.perform(get("/api/vehicle-models").param("shopId", "99"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        verify(service).findVehicleModels(3L);
        Map<String, Object> data = JsonPath.read(body, "$.data");
        assertThat(data.keySet()).containsExactlyInAnyOrder("items", "totalModels");
        Map<String, Object> item = JsonPath.read(body, "$.data.items[0]");
        assertThat(item.keySet()).containsExactlyInAnyOrder("model", "vehicleCount", "lastRegisteredAt");
        assertThat(item).containsEntry("model", "쏘렌토").containsEntry("vehicleCount", 3).containsEntry("lastRegisteredAt", "2026-12-02T15:20:00");
        assertThat((Integer) JsonPath.read(body, "$.data.totalModels")).isEqualTo(1);
    }
}
