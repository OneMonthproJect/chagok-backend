package com.wanted.chagok.screen.target;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wanted.chagok.domain.cycle.api.CycleNote;
import com.wanted.chagok.domain.cycle.api.ItemStatus;
import com.wanted.chagok.global.auth.CurrentStaff;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.auth.StaffRole;
import com.wanted.chagok.global.error.GlobalExceptionHandler;
import com.wanted.chagok.screen.target.controller.TargetController;
import com.wanted.chagok.screen.target.dto.TargetListResponse;
import com.wanted.chagok.screen.target.dto.MessageDraftResponse;
import com.wanted.chagok.screen.target.service.MessageDraftService;
import com.wanted.chagok.screen.target.service.TargetService;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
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
 * API 14 재점검 대상 목록의 응답 모양 (08 14번). Service는 가짜, 보안 필터 없음(DB 없음).
 * 로그인 계정은 고정 {@code LoginStaff}(shopId 3)를 주입한다. 401·403은 EndpointGuardTest(db 태그).
 */
class TargetControllerTest {

    private static final LoginStaff STAFF = new LoginStaff(7L, 3L, StaffRole.MECHANIC);

    private final TargetService service = mock(TargetService.class);

    private final MessageDraftService draftService = mock(MessageDraftService.class);

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new TargetController(service, draftService, new com.wanted.chagok.global.web.ShopResponseCache(0, 1, java.time.Clock.systemUTC())))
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
    @DisplayName("14 성공: 08 응답 모양, shopId는 토큰의 값, 예약 있음은 객체·없음은 null, targetItems의 lastDecline·lastCaution은 값이 있으면 { date, memo }·없으면 null")
    void success() throws Exception {
        when(service.getTargets(3L)).thenReturn(new TargetListResponse(LocalDate.of(2026, 11, 24), List.of(
            new TargetListResponse.Item(2L, "이영희", "010-0000-0002", 2L, "34나0002",
                List.of(new TargetListResponse.TargetItem(1L, "엔진오일", ItemStatus.DUE,
                    LocalDate.of(2026, 11, 14), LocalDate.of(2026, 5, 14),
                    new CycleNote(LocalDate.of(2026, 10, 24), "다음에 하겠다고 함"), null)),
                new TargetListResponse.ActiveReservation(3L, LocalDateTime.of(2026, 11, 26, 10, 0)), LocalDate.of(2026, 11, 20)),
            new TargetListResponse.Item(1L, "김민수", "010-0000-0001", 1L, "12가0001",
                List.of(new TargetListResponse.TargetItem(1L, "엔진오일", ItemStatus.DUE,
                    LocalDate.of(2026, 11, 17), LocalDate.of(2026, 5, 17), null, null)),
                null, null))));

        mvc.perform(get("/api/targets"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.data.asOf").value("2026-11-24"))
            .andExpect(jsonPath("$.data.items.length()").value(2))
            .andExpect(jsonPath("$.data.items[0].customerId").value(2))
            .andExpect(jsonPath("$.data.items[0].customerName").value("이영희"))
            .andExpect(jsonPath("$.data.items[0].phone").value("010-0000-0002"))
            .andExpect(jsonPath("$.data.items[0].vehicleId").value(2))
            .andExpect(jsonPath("$.data.items[0].plateNumber").value("34나0002"))
            .andExpect(jsonPath("$.data.items[0].contactedAt").value("2026-11-20"))
            .andExpect(jsonPath("$.data.items[1].contactedAt").value(org.hamcrest.Matchers.nullValue()))
            .andExpect(jsonPath("$.data.items[0].targetItems[0].itemId").value(1))
            .andExpect(jsonPath("$.data.items[0].targetItems[0].name").value("엔진오일"))
            .andExpect(jsonPath("$.data.items[0].targetItems[0].status").value("DUE"))
            .andExpect(jsonPath("$.data.items[0].targetItems[0].nextDueDate").value("2026-11-14"))
            .andExpect(jsonPath("$.data.items[0].targetItems[0].baseDate").value("2026-05-14"))
            .andExpect(jsonPath("$.data.items[0].targetItems[0].lastDecline.date").value("2026-10-24"))
            .andExpect(jsonPath("$.data.items[0].targetItems[0].lastDecline.memo").value("다음에 하겠다고 함"))
            .andExpect(jsonPath("$.data.items[0].targetItems[0].lastCaution").isEmpty())
            .andExpect(jsonPath("$.data.items[1].targetItems[0].lastDecline").isEmpty())
            .andExpect(jsonPath("$.data.items[1].targetItems[0].lastCaution").isEmpty())
            .andExpect(jsonPath("$.data.items[0].activeReservation.reservationId").value(3))
            .andExpect(jsonPath("$.data.items[0].activeReservation.reservedAt").value("2026-11-26T10:00:00"))
            .andExpect(jsonPath("$.data.items[1].activeReservation").isEmpty());

        verify(service).getTargets(3L);
    }

    @Test
    @DisplayName("14 대상이 없으면 items는 빈 배열이다 (null이 아니다)")
    void empty() throws Exception {
        when(service.getTargets(3L)).thenReturn(new TargetListResponse(LocalDate.of(2026, 11, 24), List.of()));

        mvc.perform(get("/api/targets"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items").isArray())
            .andExpect(jsonPath("$.data.items.length()").value(0));
    }

    @Test
    @DisplayName("28 문자 초안: 08 응답 모양 {customerId, phone, text}, 정비소는 토큰의 값(3)")
    void messageDraft() throws Exception {
        when(draftService.draft(3L, 2L)).thenReturn(new MessageDraftResponse(2L, "010-0000-0002", "[차곡카센터] 이영희님, 안녕하세요."));

        mvc.perform(get("/api/targets/2/message-draft"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.data.customerId").value(2))
            .andExpect(jsonPath("$.data.phone").value("010-0000-0002"))
            .andExpect(jsonPath("$.data.text").value("[차곡카센터] 이영희님, 안녕하세요."))
            .andExpect(jsonPath("$.error").isEmpty());
        org.mockito.Mockito.verify(draftService).draft(3L, 2L);
    }

    @Test
    @DisplayName("28 동의하지 않은·다른 정비소 고객 → 404 NOT_FOUND, 고객 id가 숫자가 아니면 400 INVALID_INPUT")
    void messageDraftErrors() throws Exception {
        when(draftService.draft(3L, 9L)).thenThrow(new com.wanted.chagok.global.error.BusinessException(com.wanted.chagok.global.error.ErrorCode.NOT_FOUND));

        mvc.perform(get("/api/targets/9/message-draft"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        mvc.perform(get("/api/targets/abc/message-draft"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"));
    }
}
