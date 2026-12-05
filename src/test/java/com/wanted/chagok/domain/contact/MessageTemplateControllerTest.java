package com.wanted.chagok.domain.contact;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wanted.chagok.domain.contact.controller.MessageTemplateController;
import com.wanted.chagok.domain.contact.dto.MessageTemplateItem;
import com.wanted.chagok.domain.contact.dto.MessageTemplateListResponse;
import com.wanted.chagok.domain.contact.dto.MessageTemplateListResponse.Variable;
import com.wanted.chagok.domain.contact.service.MessageTemplateService;
import com.wanted.chagok.global.auth.CurrentStaff;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.auth.StaffRole;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.global.error.GlobalExceptionHandler;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

/**
 * API 62~64의 요청·응답 모양과 오류 매핑 (P2-A2). Service는 가짜, 보안 필터 없음(DB 없음). 로그인 계정은 고정 {@code LoginStaff}
 * (shopId 3, staffId 7, 사장)를 주입해 "정비소·계정은 토큰에서만 온다"를 본다. 사장 전용(403)은 EndpointGuardTest가 본다.
 */
class MessageTemplateControllerTest {

    private static final LoginStaff STAFF = new LoginStaff(7L, 3L, StaffRole.OWNER);

    private final MessageTemplateService service = mock(MessageTemplateService.class);

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new MessageTemplateController(service))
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

    private static MessageTemplateItem item(boolean isDefault, int version) {
        return new MessageTemplateItem("CYCLE", "{차량목록}", isDefault, version,
            isDefault ? null : LocalDateTime.of(2026, 12, 3, 10, 0));
    }

    @Test
    @DisplayName("62 성공: {variables[{key,label}], items[{type,body,isDefault,version,updatedAt}]}, 정비소는 토큰의 값(3)")
    void list() throws Exception {
        when(service.list(3L)).thenReturn(new MessageTemplateListResponse(
            List.of(new Variable("{차량목록}", "차량 목록")), List.of(item(true, 0))));

        mvc.perform(get("/api/message-templates"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.variables[0].key").value("{차량목록}"))
            .andExpect(jsonPath("$.data.items[0].type").value("CYCLE"))
            .andExpect(jsonPath("$.data.items[0].isDefault").value(true))
            .andExpect(jsonPath("$.data.items[0].version").value(0))
            .andExpect(jsonPath("$.data.items[0].updatedAt").isEmpty());
    }

    @Test
    @DisplayName("63 성공: 정비소·계정은 토큰의 값(3·7), 본문의 shopId는 읽지 않는다 (X8)")
    void save() throws Exception {
        when(service.save(eq(3L), eq(7L), eq("CYCLE"), any(), anyInt())).thenReturn(item(false, 1));

        mvc.perform(put("/api/message-templates/CYCLE").contentType(MediaType.APPLICATION_JSON)
                .content("{\"body\":\"{차량목록}\",\"version\":0,\"shopId\":99}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.isDefault").value(false))
            .andExpect(jsonPath("$.data.version").value(1));

        verify(service).save(3L, 7L, "CYCLE", "{차량목록}", 0);
    }

    @Test
    @DisplayName("63 body·version 누락 → 400 INVALID_INPUT(fieldErrors), service 호출 없음")
    void saveMissingFields() throws Exception {
        mvc.perform(put("/api/message-templates/CYCLE").contentType(MediaType.APPLICATION_JSON).content("{\"version\":0}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("body"));
        mvc.perform(put("/api/message-templates/CYCLE").contentType(MediaType.APPLICATION_JSON).content("{\"body\":\"x\"}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("version"));

        verify(service, never()).save(anyLong(), anyLong(), any(), any(), anyInt());
    }

    @Test
    @DisplayName("63 version 충돌 → 409 CONCURRENT_MODIFICATION")
    void saveConflict() throws Exception {
        when(service.save(anyLong(), anyLong(), any(), any(), anyInt()))
            .thenThrow(new BusinessException(ErrorCode.CONCURRENT_MODIFICATION));

        mvc.perform(put("/api/message-templates/CYCLE").contentType(MediaType.APPLICATION_JSON)
                .content("{\"body\":\"{차량목록}\",\"version\":3}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("CONCURRENT_MODIFICATION"));
    }

    @Test
    @DisplayName("63·64 type 밖의 값 → service의 400 INVALID_INPUT(fieldErrors[].field = type)이 그대로 나간다")
    void unknownType() throws Exception {
        when(service.save(anyLong(), anyLong(), eq("BIRTHDAY"), any(), anyInt()))
            .thenThrow(BusinessException.invalidField("type", "지원하지 않는 유형입니다."));
        when(service.reset(3L, "BIRTHDAY")).thenThrow(BusinessException.invalidField("type", "지원하지 않는 유형입니다."));

        mvc.perform(put("/api/message-templates/BIRTHDAY").contentType(MediaType.APPLICATION_JSON)
                .content("{\"body\":\"{차량목록}\",\"version\":0}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("type"));
        mvc.perform(delete("/api/message-templates/BIRTHDAY"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("type"));
    }

    @Test
    @DisplayName("64 성공: 기본 문장·isDefault=true·version=0, 정비소는 토큰의 값(3)")
    void reset() throws Exception {
        when(service.reset(3L, "CYCLE")).thenReturn(item(true, 0));

        mvc.perform(delete("/api/message-templates/CYCLE"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.isDefault").value(true))
            .andExpect(jsonPath("$.data.version").value(0));
    }
}
