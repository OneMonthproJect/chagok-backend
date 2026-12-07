package com.wanted.chagok.screen;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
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
import com.wanted.chagok.screen.stats.controller.ReportController;
import com.wanted.chagok.screen.stats.dto.ReportResponse;
import com.wanted.chagok.screen.stats.service.ReportService;
import com.wanted.chagok.screen.target.controller.BriefingController;
import com.wanted.chagok.screen.target.dto.BriefingResponse;
import com.wanted.chagok.screen.target.service.BriefingService;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * API 57·58 운영 지원 (P1-보완 04): 실제 보안 규칙·전역 처리기를 거친 권한·응답 모양. 서비스는 목.
 * 사장만 200, 정비사 403, 서비스 관리자 403, 토큰 없음 401(#315 ⑯). 산식은 {@code BriefingServiceTest}·{@code ReportServiceTest}.
 */
@WebMvcTest({BriefingController.class, ReportController.class})
@Import({SecurityConfig.class, TestAccountStatusConfig.class, ClockConfig.class, JacksonConfig.class, GlobalExceptionHandler.class,
    com.wanted.chagok.global.config.ResponseCacheConfig.class})
@TestPropertySource(properties = {"chagok.jwt.secret=" + InsightsControllerTest.SECRET, "chagok.response-cache.ttl-seconds=0"})
class InsightsControllerTest {

    static final String SECRET = "test-secret-test-secret-test-secret-0123456789";
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 30);

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private BriefingService briefingService;

    @MockitoBean
    private ReportService reportService;

    private String token(String role) {
        return "Bearer " + TestJwts.sign(SECRET, TestJwts.staff(7, 1, role, Instant.now().plusSeconds(3_600)));
    }

    private String admin() {
        return "Bearer " + TestJwts.sign(SECRET, TestJwts.admin(1, Instant.now().plusSeconds(3_600)));
    }

    @Test
    @DisplayName("57: 사장은 토큰 shopId로 조회하고 date·today·tasks·topTask·distinctCustomerCount·inventory·slots 모양(P2-E2 확장 포함), 연락처 키 없음")
    void briefing_ownerShape() throws Exception {
        java.util.Map<String, Integer> byStatus = new java.util.LinkedHashMap<>();
        byStatus.put("RESERVED", 2);
        byStatus.put("IN_PROGRESS", 1);
        byStatus.put("COMPLETED", 0);
        byStatus.put("CANCELED", 1);
        byStatus.put("NO_SHOW", 0);
        when(briefingService.getBriefing(1L)).thenReturn(new BriefingResponse(TODAY, new BriefingResponse.Today(byStatus, 3),
            List.of(new BriefingResponse.Task("DUE_NOT_CONTACTED", 2, 1, "CUSTOMER", "이유",
                List.of(new BriefingResponse.TaskItem(null, 10, "최지은", 11L, "12가0011", TODAY.minusDays(3))))),
            "DUE_NOT_CONTACTED", 1, new BriefingResponse.Inventory(12, 1, 2),
            new BriefingResponse.Slots(List.of(new BriefingResponse.Day(TODAY.plusDays(1), 0, false),
                new BriefingResponse.Day(TODAY.plusDays(2), 0, true)), List.of(TODAY.plusDays(1)), "안내")));

        mvc.perform(get("/api/insights/briefing").param("shopId", "2").header("Authorization", token("OWNER")))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.date").value("2026-11-30"))
            .andExpect(jsonPath("$.data.today.byStatus.RESERVED").value(2))
            .andExpect(jsonPath("$.data.today.byStatus.NO_SHOW").value(0))
            .andExpect(jsonPath("$.data.today.contacts").value(3))
            .andExpect(jsonPath("$.data.topTask").value("DUE_NOT_CONTACTED"))
            .andExpect(jsonPath("$.data.inventory.total").value(12))
            .andExpect(jsonPath("$.data.inventory.out").value(1))
            .andExpect(jsonPath("$.data.inventory.low").value(2))
            .andExpect(jsonPath("$.data.slots.days[0].closed").value(false))
            .andExpect(jsonPath("$.data.slots.days[1].closed").value(true))
            .andExpect(jsonPath("$.data.tasks[0].key").value("DUE_NOT_CONTACTED"))
            .andExpect(jsonPath("$.data.tasks[0].count").value(2))
            .andExpect(jsonPath("$.data.tasks[0].targetCount").value(1))
            .andExpect(jsonPath("$.data.tasks[0].items[0].reservationId").isEmpty())
            .andExpect(jsonPath("$.data.tasks[0].items[0].customerName").value("최지은"))
            .andExpect(jsonPath("$.data.tasks[0].items[0].date").value("2026-11-27"))
            .andExpect(jsonPath("$.data.tasks[0].items[0].phone").doesNotExist())
            .andExpect(jsonPath("$.data.distinctCustomerCount").value(1))
            .andExpect(jsonPath("$.data.slots.days[0].count").value(0))
            .andExpect(jsonPath("$.data.slots.lowest[0]").value("2026-12-01"))
            .andExpect(jsonPath("$.data.slots.hint").value("안내"));
        verify(briefingService).getBriefing(1L);
    }

    @Test
    @DisplayName("57·58: 정비사 403, 서비스 관리자 403, 토큰 없음 401 — 서비스까지 가지 않는다")
    void ownerOnly() throws Exception {
        for (String path : new String[] {"/api/insights/briefing", "/api/insights/report"}) {
            mvc.perform(get(path).header("Authorization", token("MECHANIC"))).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
            mvc.perform(get(path).header("Authorization", admin())).andExpect(status().isForbidden());
            mvc.perform(get(path)).andExpect(status().isUnauthorized());
        }
        verify(briefingService, never()).getBriefing(anyLong());
        verify(reportService, never()).report(anyLong(), any(), any());
    }

    @Test
    @DisplayName("58: from·to를 넘기고(생략 가능), 비율 null은 키가 있고 값이 null, 날짜 형식 오류는 그 쿼리 400")
    void report_paramsAndNullRates() throws Exception {
        ReportResponse report = new ReportResponse(new ReportResponse.Period(TODAY.minusDays(6), TODAY, 7),
            new ReportResponse.Period(TODAY.minusDays(13), TODAY.minusDays(7), 7),
            new ReportResponse.Reservations(0, Map.of("CANCELED", 0L), java.util.Collections.singletonMap("CANCELED", null), null, null, 0, 0, 0, 0),
            List.of(new ReportResponse.DayCount(TODAY, 0, 0)), List.of(), List.of(), List.of(),
            new ReportResponse.Visits(0, 0, 0, 0, null), new ReportResponse.Contacts(0, Map.of(), Map.of(), 0, null),
            new ReportResponse.CanceledNotRebooked(0, List.of()),
            new ReportResponse.Cancellations(0, 0, 0, null, Map.of("SAME_DAY", 0L, "D1_2", 0L, "D3_7", 0L, "D8_PLUS", 0L), null, 0),
            List.of(), List.of(), List.of(), true,
            List.of(new ReportResponse.Comparison("CANCEL_RATE", "RATE", null, null, 0, 0, null, false, null)),
            List.of(new ReportResponse.ChartSummary("TREND", List.of("이 기간 예약 기록이 없습니다."), List.of())),
            List.of(new ReportResponse.OutcomeCell("MONDAY", 10, 5, 1, 1)),
            new ReportResponse.NoShows(0, 0, 0, new ReportResponse.Recovery(0, 0, null, 0), new ReportResponse.Recovery(0, 0, null, 0),
                new ReportResponse.Recovery(0, 0, null, 0), 0, new ReportResponse.NoShowNotRecovered(0, List.of())),
            null, List.of(), new ReportResponse.Vehicles(List.of(), 0, List.of(), 0, 0, List.of(), 0, 0, List.of(), "NOT_AVAILABLE"));
        when(reportService.report(eq(1L), any(), any())).thenReturn(report);

        mvc.perform(get("/api/insights/report").param("from", "2026-11-24").param("to", "2026-11-30").header("Authorization", token("OWNER")))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.period.days").value(7))
            .andExpect(jsonPath("$.data.sampleSufficient").doesNotExist())   // PM #315 ①: 10건 경향 기준 없앰
            .andExpect(jsonPath("$.data.byDay[0].date").value("2026-11-30"))
            .andExpect(jsonPath("$.data.byWeekdayHour").isArray())
            .andExpect(jsonPath("$.data.cancellations.withTime").value(0))                  // ㉑ 새 블록
            .andExpect(jsonPath("$.data.includesToday").value(true))                        // P2-E2 1단계
            .andExpect(jsonPath("$.data.vehicles.makerFuel").value("NOT_AVAILABLE"))         // P2-E3 제조사·연료 데이터 없음 표시
            .andExpect(jsonPath("$.data.comparison[0].key").value("CANCEL_RATE"))
            .andExpect(jsonPath("$.data.comparison[0].current").hasJsonPath())               // 분모 0 → null이어도 키는 있다
            .andExpect(jsonPath("$.data.comparison[0].direction").hasJsonPath())
            .andExpect(jsonPath("$.data.summaries[0].sentences[0]").value("이 기간 예약 기록이 없습니다."))
            .andExpect(jsonPath("$.data.cancellations.rebookedWithin14DaysRate").hasJsonPath())
            .andExpect(jsonPath("$.data.cancellations.rebookedWithin14DaysRate").isEmpty())
            .andExpect(jsonPath("$.data.cancellations.leadTime.SAME_DAY").value(0))
            .andExpect(jsonPath("$.data.reservations.cancelRate").hasJsonPath())
            .andExpect(jsonPath("$.data.reservations.cancelRate").isEmpty())
            .andExpect(jsonPath("$.data.reservations.byStatusRate.CANCELED").hasJsonPath())
            .andExpect(jsonPath("$.data.reservations.byStatusRate.CANCELED").isEmpty())
            .andExpect(jsonPath("$.data.reservations.totalChange").value(0))
            .andExpect(jsonPath("$.data.reservations.pastReservations").value(0))   // 노쇼율 분모(표본 적음 표시용)
            .andExpect(jsonPath("$.data.contacts.conversionRate").doesNotExist())   // PM 결정 5장 ④: 전환율 산정 안 함
            .andExpect(jsonPath("$.data.visits.returningRate").isEmpty())
            .andExpect(jsonPath("$.data.suggestions").isArray());
        verify(reportService).report(1L, LocalDate.parse("2026-11-24"), TODAY);

        mvc.perform(get("/api/insights/report").header("Authorization", token("OWNER"))).andExpect(status().isOk());
        verify(reportService).report(1L, null, null);

        mvc.perform(get("/api/insights/report").param("from", "20261124").header("Authorization", token("OWNER")))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("from"));
    }
}
