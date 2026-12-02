package com.wanted.chagok.domain.shop;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wanted.chagok.domain.shop.controller.ShopAdminController;
import com.wanted.chagok.domain.shop.dto.ShopListItem;
import com.wanted.chagok.domain.shop.dto.ShopStatusResponse;
import com.wanted.chagok.domain.shop.service.ShopService;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.global.error.GlobalExceptionHandler;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** API 31·33·34 응답 모양과 오류 매핑 (08 8.1). 보안 필터 없이 MVC만 띄운다. 401·403·실제 DB는 ShopAdminDbTest. */
class ShopAdminControllerTest {

    private final ShopService shopService = mock(ShopService.class);

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new ShopAdminController(shopService))
        .setControllerAdvice(new GlobalExceptionHandler())
        .build();

    @Test
    @DisplayName("31 응답: data[{ shopId, name, status, createdAt }] — 그 밖의 필드 없음")
    void listShape() throws Exception {
        when(shopService.findAll()).thenReturn(List.of(
            new ShopListItem(1, "차곡카센터", "ACTIVE", LocalDateTime.of(2026, 11, 1, 9, 0)),
            new ShopListItem(3, "새길카센터", "SUSPENDED", LocalDateTime.of(2026, 11, 24, 10, 0))));

        mvc.perform(get("/api/admin/shops"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.error").isEmpty())
            .andExpect(jsonPath("$.data.length()").value(2))
            .andExpect(jsonPath("$.data[0].shopId").value(1))
            .andExpect(jsonPath("$.data[0].name").value("차곡카센터"))
            .andExpect(jsonPath("$.data[0].status").value("ACTIVE"))
            .andExpect(jsonPath("$.data[0].createdAt").value("2026-11-01T09:00:00"))
            .andExpect(jsonPath("$.data[0].phone").doesNotExist())
            .andExpect(jsonPath("$.data[1].status").value("SUSPENDED"));
    }

    @Test
    @DisplayName("33·34 응답: data { shopId, status }")
    void statusShape() throws Exception {
        when(shopService.suspend(3)).thenReturn(new ShopStatusResponse(3, "SUSPENDED"));
        when(shopService.resume(3)).thenReturn(new ShopStatusResponse(3, "ACTIVE"));

        mvc.perform(post("/api/admin/shops/3/suspend"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.shopId").value(3))
            .andExpect(jsonPath("$.data.status").value("SUSPENDED"));
        mvc.perform(post("/api/admin/shops/3/resume"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status").value("ACTIVE"));
    }

    @Test
    @DisplayName("33·34: 없는 정비소 404, 이미 그 상태 409, 경로 id가 숫자가 아니면 400")
    void errors() throws Exception {
        when(shopService.suspend(999)).thenThrow(new BusinessException(ErrorCode.NOT_FOUND));
        when(shopService.resume(2)).thenThrow(new BusinessException(ErrorCode.INVALID_STATUS_TRANSITION));

        mvc.perform(post("/api/admin/shops/999/suspend"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        mvc.perform(post("/api/admin/shops/2/resume"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("INVALID_STATUS_TRANSITION"));
        mvc.perform(post("/api/admin/shops/abc/suspend"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"));
    }
}
