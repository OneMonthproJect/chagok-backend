package com.wanted.chagok.domain.shop;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wanted.chagok.domain.shop.controller.ShopLookupController;
import com.wanted.chagok.domain.shop.dto.AddressSearchResponse;
import com.wanted.chagok.domain.shop.dto.BusinessStatusResponse;
import com.wanted.chagok.domain.shop.service.ShopLookupService;
import com.wanted.chagok.global.error.GlobalExceptionHandler;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** API 59·60 응답 모양과 요청 검증 (chagok-docs#317 02-2). 보안 필터 없이 MVC만. 401·403은 EndpointGuardTest. */
class ShopLookupControllerTest {

    private final ShopLookupService service = mock(ShopLookupService.class);

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new ShopLookupController(service))
        .setControllerAdvice(new GlobalExceptionHandler())
        .build();

    @Test
    @DisplayName("59 응답: data { status, items[{ roadAddress, jibunAddress, zipCode }], page, size, totalElements, totalPages }")
    void addressShape() throws Exception {
        when(service.searchAddress("세종대로", 0)).thenReturn(new AddressSearchResponse("OK",
            List.of(new AddressSearchResponse.Item("서울특별시 중구 세종대로 110", "서울특별시 중구 태평로1가 31", "04524")), 0, 10, 1, 1));

        mvc.perform(get("/api/admin/address-search").param("keyword", "세종대로").param("page", "0"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.data.status").value("OK"))
            .andExpect(jsonPath("$.data.items[0].roadAddress").value("서울특별시 중구 세종대로 110"))
            .andExpect(jsonPath("$.data.items[0].jibunAddress").value("서울특별시 중구 태평로1가 31"))
            .andExpect(jsonPath("$.data.items[0].zipCode").value("04524"))
            .andExpect(jsonPath("$.data.page").value(0))
            .andExpect(jsonPath("$.data.size").value(10))
            .andExpect(jsonPath("$.data.totalElements").value(1))
            .andExpect(jsonPath("$.data.totalPages").value(1));
    }

    @Test
    @DisplayName("59 page가 숫자가 아니면 400 INVALID_INPUT(page)")
    void addressPageType() throws Exception {
        mvc.perform(get("/api/admin/address-search").param("keyword", "세종대로").param("page", "x"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("page"));
    }

    @Test
    @DisplayName("60 응답: data { brn, status, closedDate, checkedAt } — 하이픈 뺀 번호로 조회")
    void statusShape() throws Exception {
        when(service.checkBusinessStatus("1234567890")).thenReturn(new BusinessStatusResponse(
            "1234567890", "CLOSED", LocalDate.of(2025, 1, 31), LocalDateTime.of(2026, 12, 3, 10, 15)));

        mvc.perform(post("/api/admin/business-status").contentType(MediaType.APPLICATION_JSON).content("{\"brn\":\" 123-45-67890 \"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.brn").value("1234567890"))
            .andExpect(jsonPath("$.data.status").value("CLOSED"))
            .andExpect(jsonPath("$.data.closedDate").value("2025-01-31"))
            .andExpect(jsonPath("$.data.checkedAt").value("2026-12-03T10:15:00"));
    }

    @Test
    @DisplayName("60 번호 형식 오류·없음 → 400 INVALID_INPUT(brn), 32·54와 같은 문구. 서비스를 부르지 않는다")
    void statusValidation() throws Exception {
        mvc.perform(post("/api/admin/business-status").contentType(MediaType.APPLICATION_JSON).content("{\"brn\":\"12345\"}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("brn"))
            .andExpect(jsonPath("$.error.fieldErrors[0].reason").value("사업자등록번호는 숫자 10자리로 입력해 주세요."));
        mvc.perform(post("/api/admin/business-status").contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("brn"))
            .andExpect(jsonPath("$.error.fieldErrors[0].reason").value("필수 입력입니다."));
        verify(service, never()).checkBusinessStatus(anyString());
    }
}
