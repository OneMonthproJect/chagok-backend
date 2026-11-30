package com.wanted.chagok.domain.contact;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wanted.chagok.domain.contact.controller.ContactController;
import com.wanted.chagok.domain.contact.dto.ContactCreateRequest;
import com.wanted.chagok.domain.contact.dto.ContactCreateResponse;
import com.wanted.chagok.domain.contact.entity.ContactResult;
import com.wanted.chagok.domain.contact.service.ContactService;
import com.wanted.chagok.global.auth.CurrentStaff;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.auth.StaffRole;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.global.error.GlobalExceptionHandler;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

/**
 * API 29 연락 결과 기록의 요청·응답 모양과 오류 매핑 (08 29번, 04 F-CON-02). Service는 가짜, 보안 필터 없음(DB 없음).
 * 로그인 계정은 토큰 대신 고정 {@code LoginStaff}(shopId 3, staffId 7, 정비사)를 주입해 "정비소·기록한 계정은 토큰에서만 온다"를
 * 확인한다. 정비사도 기록할 수 있다(D-57). 401·403은 EndpointGuardTest(db 태그)가 본다.
 */
class ContactControllerTest {

    private static final LoginStaff STAFF = new LoginStaff(7L, 3L, StaffRole.MECHANIC);

    private final ContactService service = mock(ContactService.class);

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new ContactController(service))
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

    private ResultActions postContact(String body) throws Exception {
        return mvc.perform(post("/api/contacts").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    @Test
    @DisplayName("29 성공: {contactId}, 정비소·계정은 토큰의 값(3·7), 본문의 shopId·staffId는 읽지 않는다 (X8)")
    void success() throws Exception {
        when(service.record(anyLong(), anyLong(), any(ContactCreateRequest.class))).thenReturn(new ContactCreateResponse(15L));

        postContact("{\"customerId\":40,\"result\":\"CONTACTED\",\"memo\":\"다음 주\",\"shopId\":99,\"staffId\":1}")
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.data.contactId").value(15))
            .andExpect(jsonPath("$.error").isEmpty());

        ArgumentCaptor<ContactCreateRequest> sent = ArgumentCaptor.forClass(ContactCreateRequest.class);
        verify(service).record(org.mockito.ArgumentMatchers.eq(3L), org.mockito.ArgumentMatchers.eq(7L), sent.capture());
        assertThat(sent.getValue().customerId()).isEqualTo(40L);
        assertThat(sent.getValue().result()).isEqualTo(ContactResult.CONTACTED);
        assertThat(sent.getValue().memo()).isEqualTo("다음 주");
    }

    @Test
    @DisplayName("29 결과 6개 값은 모두 받고, 메모는 없어도 된다")
    void allResultsAccepted() throws Exception {
        when(service.record(anyLong(), anyLong(), any(ContactCreateRequest.class))).thenReturn(new ContactCreateResponse(1L));

        for (ContactResult result : ContactResult.values()) {
            postContact("{\"customerId\":40,\"result\":\"" + result.name() + "\"}").andExpect(status().isOk());
        }
    }

    @Test
    @DisplayName("29 customerId·result 누락, 알 수 없는 result, 메모 201자 → 400 INVALID_INPUT, service 호출 없음")
    void invalidRequests() throws Exception {
        postContact("{\"result\":\"CONTACTED\"}")
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("customerId"));
        postContact("{\"customerId\":40}")
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("result"));
        postContact("{\"customerId\":40,\"result\":\"CALLED\"}")
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"));
        postContact("{\"customerId\":40,\"result\":\"ABSENT\",\"memo\":\"" + "가".repeat(201) + "\"}")
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("memo"));
        postContact("{\"customerId\":40,\"result\":\"ABSENT\",\"memo\":\"" + "가".repeat(200) + "\"}")
            .andExpect(status().isOk());

        verify(service, org.mockito.Mockito.times(1)).record(anyLong(), anyLong(), any());
    }

    @Test
    @DisplayName("N4 customerId가 숫자가 아니거나 result가 6개 밖 값이면 400 INVALID_INPUT이고 fieldErrors는 빈 배열 (본문을 읽을 수 없음, 08 0.2)")
    void unreadableBodyHasNoFieldErrors() throws Exception {
        postContact("{\"customerId\":\"abc\",\"result\":\"ABSENT\"}")
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
            .andExpect(jsonPath("$.error.fieldErrors").isEmpty());
        postContact("{\"customerId\":40,\"result\":\"CALLED\"}")
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors").isEmpty());
        verify(service, never()).record(anyLong(), anyLong(), any());
    }

    @Test
    @DisplayName("29 다른 정비소·없는 고객 → 404 NOT_FOUND (service의 오류가 그대로)")
    void notFound() throws Exception {
        when(service.record(anyLong(), anyLong(), any())).thenThrow(new BusinessException(ErrorCode.NOT_FOUND));

        postContact("{\"customerId\":40,\"result\":\"ABSENT\"}")
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        verify(service, never()).record(org.mockito.ArgumentMatchers.eq(99L), anyLong(), any());
    }
}
