package com.wanted.chagok.domain.shop;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wanted.chagok.domain.shop.controller.ShopAdminController;
import com.wanted.chagok.domain.shop.dto.ShopInfoResponse;
import com.wanted.chagok.domain.shop.dto.ShopInfoUpdateRequest;
import org.springframework.http.MediaType;
import com.wanted.chagok.domain.shop.dto.ShopListItem;
import com.wanted.chagok.domain.shop.dto.ShopStatusResponse;
import com.wanted.chagok.domain.shop.service.ShopService;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.global.auth.LoginAdmin;
import com.wanted.chagok.global.error.GlobalExceptionHandler;
import com.wanted.chagok.global.response.ApiResponse.FieldErrorDetail;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** API 31·33·34(08 8.1)·53·54(chagok-docs#301) 응답 모양과 오류 매핑. 보안 필터 없이 MVC만 띄운다. 401·403·실제 DB는 ShopAdminDbTest. */
class ShopAdminControllerTest {

    private final ShopService shopService = mock(ShopService.class);

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new ShopAdminController(shopService))
        .setControllerAdvice(new GlobalExceptionHandler())
        .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
        .build();

    // 54는 변경 이력의 actor로 토큰의 관리자 id를 쓴다(D-104)
    @BeforeEach
    void loginAsAdmin() {
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(new LoginAdmin(7), null, List.of()));
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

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
    @DisplayName("53 응답: data { shopId, name, phone, brn, shopAddress, version } — 상태·생성일 없음")
    void infoShape() throws Exception {
        when(shopService.findInfo(3)).thenReturn(new ShopInfoResponse(3, "새길카센터", "02-0000-0003", "1234567890", "서울시 새길구 새길로 1", 2));

        mvc.perform(get("/api/admin/shops/3"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.data.shopId").value(3))
            .andExpect(jsonPath("$.data.name").value("새길카센터"))
            .andExpect(jsonPath("$.data.phone").value("02-0000-0003"))
            .andExpect(jsonPath("$.data.brn").value("1234567890"))
            .andExpect(jsonPath("$.data.shopAddress").value("서울시 새길구 새길로 1"))
            .andExpect(jsonPath("$.data.version").value(2))
            .andExpect(jsonPath("$.data.status").doesNotExist())
            .andExpect(jsonPath("$.data.createdAt").doesNotExist());
    }

    @Test
    @DisplayName("54: 네 칸(공백 뺀 값)과 version, 토큰의 관리자 id를 서비스에 넘기고, 그 밖의 필드는 무시하며, 응답은 53과 같은 모양")
    void updateInfoPassesOnlyFourFields() throws Exception {
        ShopInfoUpdateRequest expected = new ShopInfoUpdateRequest("새길카센터", "02-0000-0033", "123-45-67890", "서울시 새길구 새길로 2", 0);
        when(shopService.updateInfo(7, 3, expected))
            .thenReturn(new ShopInfoResponse(3, "새길카센터", "02-0000-0033", "1234567890", "서울시 새길구 새길로 2", 1));

        mvc.perform(patch("/api/admin/shops/3").contentType(MediaType.APPLICATION_JSON).content("""
                { "name": " 새길카센터 ", "phone": "02-0000-0033", "brn": "123-45-67890", "shopAddress": "서울시 새길구 새길로 2", "version": 0,
                  "shopId": 99, "status": "SUSPENDED", "createdAt": "2020-01-01T00:00:00", "owner": { "loginId": "x" } }
                """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.shopId").value(3))
            .andExpect(jsonPath("$.data.brn").value("1234567890"))
            .andExpect(jsonPath("$.data.version").value(1))
            .andExpect(jsonPath("$.data.status").doesNotExist());
        verify(shopService).updateInfo(7, 3, expected);
    }

    @Test
    @DisplayName("54: 형식 오류는 400 fieldErrors(문구 32와 같음)이고 서비스를 부르지 않는다 — 입력값은 응답에 싣지 않는다")
    void updateInfoValidation() throws Exception {
        mvc.perform(patch("/api/admin/shops/3").contentType(MediaType.APPLICATION_JSON)
                .content("{ \"name\": \"\", \"phone\": \"02-0000-0033\", \"brn\": \"999-99-9999\", \"shopAddress\": \"주소\", \"version\": 0 }"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
            .andExpect(jsonPath("$.error.fieldErrors[?(@.field=='name')].reason").value("필수 입력입니다."))
            .andExpect(jsonPath("$.error.fieldErrors[?(@.field=='brn')].reason").value("사업자등록번호는 숫자 10자리로 입력해 주세요."))
            .andExpect(jsonPath("$.error.fieldErrors.length()").value(2))
            .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("999-99-9999"))));
        mvc.perform(patch("/api/admin/shops/3").contentType(MediaType.APPLICATION_JSON).content("not json"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"));
        verify(shopService, never()).updateInfo(anyLong(), anyLong(), any());
    }

    @Test
    @DisplayName("53·54: 없는 정비소 404, 경로 id가 숫자가 아니면 400")
    void infoErrors() throws Exception {
        when(shopService.findInfo(999)).thenThrow(new BusinessException(ErrorCode.NOT_FOUND));
        when(shopService.updateInfo(anyLong(), anyLong(), any())).thenThrow(new BusinessException(ErrorCode.NOT_FOUND));
        String valid = "{ \"name\": \"이름\", \"phone\": \"02-0000-0033\", \"brn\": \"1234567890\", \"shopAddress\": \"주소\", \"version\": 0 }";

        mvc.perform(get("/api/admin/shops/999"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        mvc.perform(patch("/api/admin/shops/999").contentType(MediaType.APPLICATION_JSON).content(valid))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        mvc.perform(get("/api/admin/shops/abc"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"));
        mvc.perform(patch("/api/admin/shops/abc").contentType(MediaType.APPLICATION_JSON).content(valid))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"));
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

    @Test
    @DisplayName("54 (D-104): version이 빠지면 400 「필수 입력입니다.」, 중복 BRN은 409 CONFLICT + fieldErrors brn, version 다름은 409 CONCURRENT_MODIFICATION")
    void updateInfoVersionAndConflicts() throws Exception {
        mvc.perform(patch("/api/admin/shops/3").contentType(MediaType.APPLICATION_JSON)
                .content("{ \"name\": \"이름\", \"phone\": \"02-0000-0033\", \"brn\": \"1234567890\", \"shopAddress\": \"주소\" }"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors[?(@.field=='version')].reason").value("필수 입력입니다."));

        String body = "{ \"name\": \"이름\", \"phone\": \"02-0000-0033\", \"brn\": \"1234567890\", \"shopAddress\": \"주소\", \"version\": 0 }";
        when(shopService.updateInfo(anyLong(), anyLong(), any())).thenThrow(new BusinessException(ErrorCode.CONFLICT,
            List.of(new FieldErrorDetail("brn", "다른 정비소에 등록된 사업자등록번호입니다.")), null, null));
        mvc.perform(patch("/api/admin/shops/3").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("CONFLICT"))
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("brn"))
            .andExpect(jsonPath("$.error.fieldErrors[0].reason").value("다른 정비소에 등록된 사업자등록번호입니다."))
            .andExpect(jsonPath("$.error.details").isEmpty());

        org.mockito.Mockito.reset(shopService);
        when(shopService.updateInfo(anyLong(), anyLong(), any())).thenThrow(new BusinessException(ErrorCode.CONCURRENT_MODIFICATION));
        mvc.perform(patch("/api/admin/shops/3").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("CONCURRENT_MODIFICATION"));
    }
}
