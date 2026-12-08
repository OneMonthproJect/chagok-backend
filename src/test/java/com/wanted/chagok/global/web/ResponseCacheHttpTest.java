package com.wanted.chagok.global.web;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wanted.chagok.global.auth.TestAccountStatusConfig;
import com.wanted.chagok.global.auth.TestJwts;
import com.wanted.chagok.global.config.ClockConfig;
import com.wanted.chagok.global.config.JacksonConfig;
import com.wanted.chagok.global.config.ResponseCacheConfig;
import com.wanted.chagok.global.config.SecurityConfig;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.GlobalExceptionHandler;
import com.wanted.chagok.global.response.ApiResponse;
import com.wanted.chagok.screen.stats.controller.CustomerStatsController;
import com.wanted.chagok.screen.stats.controller.ReportController;
import com.wanted.chagok.screen.stats.dto.CustomerStatsResponse;
import com.wanted.chagok.screen.stats.service.CustomerStatsService;
import com.wanted.chagok.screen.stats.service.ReportService;
import com.wanted.chagok.screen.target.controller.BriefingController;
import com.wanted.chagok.screen.target.controller.TargetController;
import com.wanted.chagok.screen.target.dto.BriefingResponse;
import com.wanted.chagok.screen.target.dto.TargetListResponse;
import com.wanted.chagok.screen.target.service.BriefingService;
import com.wanted.chagok.screen.target.service.MessageDraftService;
import com.wanted.chagok.screen.target.service.TargetService;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 응답 캐시를 <b>켠 채</b> 실제 보안 필터 체인 뒤에서 도는 {@link ShopCacheEvictionFilter}와 캐시 적중을 확인한다 (L3: 정비소 격리·권한).
 * 다른 Spring 시험은 build.gradle에서 캐시를 끈다({@code ttl-seconds=0}). 그 시험들이 가리는 "쓰기 뒤 GET이 새 값을 주는가·필터가 Security 뒤에서
 * 로그인 사용자를 보는가·A 정비소의 쓰기가 B의 캐시를 비우지 않는가·정비사의 57이 403이고 캐시에 닿지 않는가"를 여기서 본다.
 * 서비스는 목이라 DB가 필요 없다. 쓰기는 이 시험 안의 {@code POST /api/probe-write}(보안상 사장·정비사 공통 {@code /api/**})로 대신한다.
 */
@WebMvcTest({BriefingController.class, ReportController.class, CustomerStatsController.class, TargetController.class, ResponseCacheHttpTest.WriteProbe.class})
@Import({SecurityConfig.class, TestAccountStatusConfig.class, ClockConfig.class, JacksonConfig.class, GlobalExceptionHandler.class,
    ResponseCacheConfig.class})
@TestPropertySource(properties = {"chagok.jwt.secret=" + ResponseCacheHttpTest.SECRET, "chagok.response-cache.ttl-seconds=60"})
class ResponseCacheHttpTest {

    static final String SECRET = "test-secret-test-secret-test-secret-0123456789";
    private static final LocalDate DAY1 = LocalDate.of(2026, 11, 24);
    private static final LocalDate DAY2 = LocalDate.of(2026, 11, 25);
    private static final LocalDate DAY3 = LocalDate.of(2026, 11, 26);

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ShopResponseCache cache;

    @MockitoBean
    private TargetService targetService;

    @MockitoBean
    private MessageDraftService messageDraftService;

    @MockitoBean
    private BriefingService briefingService;

    @MockitoBean
    private ReportService reportService;

    @MockitoBean
    private CustomerStatsService customerStatsService;

    /** 쓰기 대용 — 보안 규칙상 {@code /api/**}라 사장·정비사 모두 통과한다. */
    @TestConfiguration
    @RestController
    static class WriteProbe {

        @PostMapping("/api/probe-write")
        ApiResponse<Void> write() {
            return ApiResponse.ok(null);
        }
    }

    @BeforeEach
    void clean() {
        cache.evictAll();
        Mockito.reset(targetService, briefingService, reportService, customerStatsService);
    }

    private static String token(long shopId, String role) {
        return "Bearer " + TestJwts.sign(SECRET, TestJwts.staff(7 + shopId, shopId, role, Instant.now().plusSeconds(3_600)));
    }

    private static String admin() {
        return "Bearer " + TestJwts.sign(SECRET, TestJwts.admin(1, Instant.now().plusSeconds(3_600)));
    }

    private static BriefingResponse briefing() {
        return new BriefingResponse(DAY1, new BriefingResponse.Today(new java.util.LinkedHashMap<>(), 0), List.of(), null, 0,
            new BriefingResponse.Inventory(0, 0, 0), new BriefingResponse.Slots(List.of(), List.of(), ""));
    }

    private static TargetListResponse targets(LocalDate asOf) {
        return new TargetListResponse(asOf, List.of());
    }

    @Test
    @DisplayName("같은 정비소의 두 번째 GET은 캐시에서 온다 — 서비스는 한 번만 불린다")
    void secondGetIsServedFromCache() throws Exception {
        when(targetService.getTargets(1L)).thenReturn(targets(DAY1), targets(DAY2));

        mvc.perform(get("/api/targets").header("Authorization", token(1, "OWNER")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.asOf").value("2026-11-24"));
        mvc.perform(get("/api/targets").header("Authorization", token(1, "OWNER")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.asOf").value("2026-11-24"));

        verify(targetService, times(1)).getTargets(1L);
    }

    @Test
    @DisplayName("쓰기(POST) 뒤의 GET은 새 값을 준다 — 필터가 Security 뒤에서 로그인 사용자의 정비소를 비운다")
    void writeEvictsSoNextGetIsFresh() throws Exception {
        when(targetService.getTargets(1L)).thenReturn(targets(DAY1), targets(DAY2));

        mvc.perform(get("/api/targets").header("Authorization", token(1, "OWNER")))
            .andExpect(jsonPath("$.data.asOf").value("2026-11-24"));
        mvc.perform(post("/api/probe-write").header("Authorization", token(1, "OWNER"))).andExpect(status().isOk());
        mvc.perform(get("/api/targets").header("Authorization", token(1, "OWNER")))
            .andExpect(jsonPath("$.data.asOf").value("2026-11-25"));

        verify(targetService, times(2)).getTargets(1L);
    }

    @Test
    @DisplayName("정비사의 쓰기도 그 정비소의 사장 화면 캐시를 비운다")
    void mechanicWriteEvictsShop() throws Exception {
        when(targetService.getTargets(1L)).thenReturn(targets(DAY1), targets(DAY2));

        mvc.perform(get("/api/targets").header("Authorization", token(1, "OWNER")))
            .andExpect(jsonPath("$.data.asOf").value("2026-11-24"));
        mvc.perform(post("/api/probe-write").header("Authorization", token(1, "MECHANIC"))).andExpect(status().isOk());
        mvc.perform(get("/api/targets").header("Authorization", token(1, "OWNER")))
            .andExpect(jsonPath("$.data.asOf").value("2026-11-25"));
    }

    @Test
    @DisplayName("A 정비소의 쓰기는 B 정비소의 캐시를 비우지 않고, 두 정비소의 응답은 섞이지 않는다")
    void shopsAreIsolated() throws Exception {
        when(targetService.getTargets(1L)).thenReturn(targets(DAY1), targets(DAY3));
        when(targetService.getTargets(2L)).thenReturn(targets(DAY2));

        mvc.perform(get("/api/targets").header("Authorization", token(1, "OWNER")))
            .andExpect(jsonPath("$.data.asOf").value("2026-11-24"));
        mvc.perform(get("/api/targets").header("Authorization", token(2, "OWNER")))
            .andExpect(jsonPath("$.data.asOf").value("2026-11-25"));

        mvc.perform(post("/api/probe-write").header("Authorization", token(1, "OWNER"))).andExpect(status().isOk());

        mvc.perform(get("/api/targets").header("Authorization", token(2, "OWNER")))
            .andExpect(jsonPath("$.data.asOf").value("2026-11-25"));
        mvc.perform(get("/api/targets").header("Authorization", token(1, "OWNER")))
            .andExpect(jsonPath("$.data.asOf").value("2026-11-26"));

        verify(targetService, times(1)).getTargets(2L);
        verify(targetService, times(2)).getTargets(1L);
    }

    @Test
    @DisplayName("권한이 없어 403으로 막힌 쓰기(서비스 관리자)는 필터에 닿지 않아 캐시를 비우지 않는다 (관리자 쓰기의 전체 비움은 ShopCacheEvictionFilterTest)")
    void forbiddenWriteDoesNotEvict() throws Exception {
        when(targetService.getTargets(1L)).thenReturn(targets(DAY1), targets(DAY2));

        mvc.perform(get("/api/targets").header("Authorization", token(1, "OWNER")))
            .andExpect(jsonPath("$.data.asOf").value("2026-11-24"));
        // 관리자는 /api/probe-write 권한이 없어 403 — 인가 단계에서 막히면 필터에 오지 않는다
        mvc.perform(post("/api/probe-write").header("Authorization", admin())).andExpect(status().isForbidden());
        mvc.perform(get("/api/targets").header("Authorization", token(1, "OWNER")))
            .andExpect(jsonPath("$.data.asOf").value("2026-11-24"));

        verify(targetService, times(1)).getTargets(1L);
    }

    @Test
    @DisplayName("토큰 없는 쓰기(401)는 캐시를 비우지 않는다")
    void unauthenticatedWriteDoesNotEvict() throws Exception {
        when(targetService.getTargets(1L)).thenReturn(targets(DAY1), targets(DAY2));

        mvc.perform(get("/api/targets").header("Authorization", token(1, "OWNER")))
            .andExpect(jsonPath("$.data.asOf").value("2026-11-24"));
        mvc.perform(post("/api/probe-write")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/targets").header("Authorization", token(1, "OWNER")))
            .andExpect(jsonPath("$.data.asOf").value("2026-11-24"));

        verify(targetService, times(1)).getTargets(1L);
    }

    @Test
    @DisplayName("정비사의 57·58은 403이고 서비스·캐시에 닿지 않는다 — 사장이 캐시한 값이 있어도 받지 못한다")
    void mechanicCannotReadInsightsEvenWhenCached() throws Exception {
        when(briefingService.getBriefing(1L)).thenReturn(briefing());
        mvc.perform(get("/api/insights/briefing").header("Authorization", token(1, "OWNER"))).andExpect(status().isOk());

        mvc.perform(get("/api/insights/briefing").header("Authorization", token(1, "MECHANIC"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/insights/report").header("Authorization", token(1, "MECHANIC"))).andExpect(status().isForbidden());

        verify(briefingService, times(1)).getBriefing(1L);
        verify(reportService, never()).report(anyLong(), Mockito.any(), Mockito.any());
    }

    @Test
    @DisplayName("API 30: 같은 정비소·같은 기간의 두 번째 GET은 캐시에서 오고, 기간이 다르면 따로 계산한다")
    void customerStatsIsCachedPerPeriod() throws Exception {
        LocalDate from = LocalDate.of(2026, 11, 1);
        when(customerStatsService.stats(1L, from, DAY1)).thenReturn(new CustomerStatsResponse(3, 1), new CustomerStatsResponse(9, 9));
        when(customerStatsService.stats(1L, from, DAY2)).thenReturn(new CustomerStatsResponse(5, 2));

        for (int i = 0; i < 2; i++) {
            mvc.perform(get("/api/stats/customers").param("from", "2026-11-01").param("to", "2026-11-24")
                    .header("Authorization", token(1, "OWNER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.newCustomers").value(3));
        }
        mvc.perform(get("/api/stats/customers").param("from", "2026-11-01").param("to", "2026-11-25")
                .header("Authorization", token(1, "OWNER")))
            .andExpect(jsonPath("$.data.newCustomers").value(5));

        verify(customerStatsService, times(1)).stats(1L, from, DAY1);
        verify(customerStatsService, times(1)).stats(1L, from, DAY2);
    }

    @Test
    @DisplayName("API 30: 정비소가 다르면 응답이 섞이지 않고, 쓰기 뒤에는 그 정비소만 새로 계산한다")
    void customerStatsIsIsolatedAndEvictedByWrite() throws Exception {
        LocalDate from = LocalDate.of(2026, 11, 1);
        when(customerStatsService.stats(1L, from, DAY1)).thenReturn(new CustomerStatsResponse(3, 1), new CustomerStatsResponse(4, 1));
        when(customerStatsService.stats(2L, from, DAY1)).thenReturn(new CustomerStatsResponse(7, 7));

        mvc.perform(get("/api/stats/customers").param("from", "2026-11-01").param("to", "2026-11-24")
                .header("Authorization", token(1, "OWNER")))
            .andExpect(jsonPath("$.data.newCustomers").value(3));
        mvc.perform(get("/api/stats/customers").param("from", "2026-11-01").param("to", "2026-11-24")
                .header("Authorization", token(2, "OWNER")))
            .andExpect(jsonPath("$.data.newCustomers").value(7));

        mvc.perform(post("/api/probe-write").header("Authorization", token(1, "OWNER"))).andExpect(status().isOk());

        mvc.perform(get("/api/stats/customers").param("from", "2026-11-01").param("to", "2026-11-24")
                .header("Authorization", token(1, "OWNER")))
            .andExpect(jsonPath("$.data.newCustomers").value(4));
        mvc.perform(get("/api/stats/customers").param("from", "2026-11-01").param("to", "2026-11-24")
                .header("Authorization", token(2, "OWNER")))
            .andExpect(jsonPath("$.data.newCustomers").value(7));

        verify(customerStatsService, times(2)).stats(1L, from, DAY1);
        verify(customerStatsService, times(1)).stats(2L, from, DAY1);
    }

    @Test
    @DisplayName("API 30: 오류(400) 응답은 캐시하지 않는다 — 같은 요청이 매번 서비스까지 간다")
    void customerStatsErrorIsNotCached() throws Exception {
        LocalDate from = LocalDate.of(2026, 11, 1);
        when(customerStatsService.stats(1L, from, DAY1)).thenThrow(BusinessException.invalidField("from", "시작일은 종료일보다 늦을 수 없습니다."));

        for (int i = 0; i < 2; i++) {
            mvc.perform(get("/api/stats/customers").param("from", "2026-11-01").param("to", "2026-11-24")
                    .header("Authorization", token(1, "MECHANIC")))
                .andExpect(status().isBadRequest());
        }

        verify(customerStatsService, times(2)).stats(1L, from, DAY1);
    }
}
