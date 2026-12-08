package com.wanted.chagok.screen.stats.controller;

import com.wanted.chagok.global.auth.CurrentStaff;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.response.ApiResponse;
import com.wanted.chagok.global.web.ShopResponseCache;
import com.wanted.chagok.screen.stats.dto.ReportResponse;
import com.wanted.chagok.screen.stats.service.ReportService;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * API 58 운영 분석 (P1-보완 04). 사장만 — {@code SecurityConfig}의 {@code /api/insights/**} OWNER 규칙(L3).
 * {@code from}·{@code to}는 선택(생략하면 오늘까지 30일), 둘 다 포함, 최대 366일(P2-E2). 형식 오류는 그 쿼리 400(0.3 타입 불일치).
 */
@RestController
public class ReportController {

    private final ReportService reportService;
    private final ShopResponseCache cache;

    public ReportController(ReportService reportService, ShopResponseCache cache) {
        this.reportService = reportService;
        this.cache = cache;
    }

    @GetMapping("/api/insights/report")
    public ApiResponse<ReportResponse> report(@CurrentStaff LoginStaff staff,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        // 권한(사장만)은 SecurityConfig가 이미 확인했다. 기간별로 짧게 캐시하고 그 정비소에 쓰기가 오면 비운다(ShopResponseCache)
        return ApiResponse.ok(cache.get(staff.shopId(), "report", from + "|" + to, () -> reportService.report(staff.shopId(), from, to)));
    }
}
