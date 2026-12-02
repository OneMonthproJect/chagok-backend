package com.wanted.chagok.screen.admin;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wanted.chagok.global.auth.LoginAdmin;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.global.error.GlobalExceptionHandler;
import com.wanted.chagok.screen.admin.controller.ShopOpenController;
import com.wanted.chagok.screen.admin.dto.ShopOpenRequest;
import com.wanted.chagok.screen.admin.dto.ShopOpenResponse;
import com.wanted.chagok.screen.admin.service.ShopOpenService;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** API 32 요청·응답 모양과 오류 매핑 (08 8.1 32). 보안 필터 없이 MVC만 띄운다. 401·403·실제 DB는 ShopOpenDbTest. */
class ShopOpenControllerTest {

    private final ShopOpenService service = mock(ShopOpenService.class);

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new ShopOpenController(service))
        .setControllerAdvice(new GlobalExceptionHandler())
        .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
        .build();

    private static final String BODY = """
        {
          "name": "새길카센터",
          "phone": "02-0000-0003",
          "brn": "123-45-67890",
          "shopAddress": "서울시 새길구 새길로 1",
          "owner": { "loginId": "owner_new01", "name": "정사장", "temporaryPassword": "Temp#1234" }
        }
        """;

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    private void loginAsAdmin(long adminId) {
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(new LoginAdmin(adminId), null, List.of()));
    }

    @Test
    @DisplayName("응답: data { shopId, ownerStaffId }, 개설한 관리자 id는 토큰에서 온다, 임시 비밀번호는 응답에 없다")
    void responseShapeAndAdminFromToken() throws Exception {
        loginAsAdmin(7);
        when(service.open(eq(7L), any(ShopOpenRequest.class))).thenReturn(new ShopOpenResponse(3, 5));

        mvc.perform(post("/api/admin/shops").contentType(MediaType.APPLICATION_JSON).content(BODY))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.error").isEmpty())
            .andExpect(jsonPath("$.data.shopId").value(3))
            .andExpect(jsonPath("$.data.ownerStaffId").value(5))
            .andExpect(jsonPath("$.data.temporaryPassword").doesNotExist());
        verify(service).open(eq(7L), any(ShopOpenRequest.class));
    }

    @Test
    @DisplayName("검증 실패는 400 INVALID_INPUT, fieldErrors는 brn·shopAddress·owner.loginId 같은 칸 이름이고 서비스는 부르지 않는다")
    void validationErrorsListFieldPaths() throws Exception {
        loginAsAdmin(7);
        String body = """
            { "name": "새길카센터", "phone": "02-0000-0003", "brn": "123-45",
              "owner": { "loginId": "Owner", "name": "정사장", "temporaryPassword": "Temp#1234" } }
            """;

        mvc.perform(post("/api/admin/shops").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
            .andExpect(jsonPath("$.error.fieldErrors[?(@.field=='brn')].reason").value("사업자등록번호는 숫자 10자리로 입력해 주세요."))
            .andExpect(jsonPath("$.error.fieldErrors[?(@.field=='shopAddress')].reason").value("필수 입력입니다."))
            .andExpect(jsonPath("$.error.fieldErrors[?(@.field=='owner.loginId')]").exists());
        verify(service, never()).open(eq(7L), any(ShopOpenRequest.class));
    }

    @Test
    @DisplayName("32: owner.temporaryPassword가 규칙을 어기면 reason은 08 8.1의 비밀번호 문구이고 값은 응답에 없다")
    void weakTemporaryPasswordReasonMatches081() throws Exception {
        loginAsAdmin(7);
        String body = """
            { "name": "새길카센터", "phone": "02-0000-0003", "brn": "1234567890", "shopAddress": "서울시 새길구 새길로 1",
              "owner": { "loginId": "owner_new01", "name": "정사장", "temporaryPassword": "shortpw" } }
            """;

        mvc.perform(post("/api/admin/shops").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
            .andExpect(jsonPath("$.error.fieldErrors[?(@.field=='owner.temporaryPassword')].reason")
                .value("영문·숫자·특수문자를 모두 포함하여 8~20자로 입력해 주세요."))
            .andExpect(content().string(not(containsString("shortpw"))));
        verify(service, never()).open(eq(7L), any(ShopOpenRequest.class));
    }

    @Test
    @DisplayName("본문이 깨진 JSON이면 400 INVALID_INPUT")
    void malformedJson() throws Exception {
        loginAsAdmin(7);
        mvc.perform(post("/api/admin/shops").contentType(MediaType.APPLICATION_JSON).content("{ not json"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"));
    }

    @Test
    @DisplayName("사장 아이디 중복(서비스의 409 CONFLICT)은 409로 그대로 나간다")
    void conflict() throws Exception {
        loginAsAdmin(7);
        when(service.open(eq(7L), any(ShopOpenRequest.class))).thenThrow(new BusinessException(ErrorCode.CONFLICT));

        mvc.perform(post("/api/admin/shops").contentType(MediaType.APPLICATION_JSON).content(BODY))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("CONFLICT"));
    }
}
