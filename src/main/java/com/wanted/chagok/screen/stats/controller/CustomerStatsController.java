package com.wanted.chagok.screen.stats.controller;

import com.wanted.chagok.global.auth.CurrentStaff;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.response.ApiResponse;
import com.wanted.chagok.global.web.ShopResponseCache;
import com.wanted.chagok.screen.stats.dto.CustomerStatsResponse;
import com.wanted.chagok.screen.stats.service.CustomerStatsService;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * API 30 신규·재방문 고객 집계 (08 8.2, F-STAT-01). 사장·정비사(06, SecurityConfig {@code /api/**}). 정비소는 토큰의
 * {@code shopId}로만 정한다(X8). {@code from}·{@code to}는 둘 다 필수이고 둘 다 포함, 상한 없음.
 */
@RestController
@RequestMapping("/api/stats/customers")
public class CustomerStatsController {

    private final CustomerStatsService customerStatsService;
    private final ShopResponseCache cache;

    public CustomerStatsController(CustomerStatsService customerStatsService, ShopResponseCache cache) {
        this.customerStatsService = customerStatsService;
        this.cache = cache;
    }

    @GetMapping
    public ApiResponse<CustomerStatsResponse> stats(@CurrentStaff LoginStaff staff,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        // 정비소·기간별로 짧게 캐시하고 그 정비소에 쓰기가 오면 비운다(ShopResponseCache). 잘못된 기간(400)은 예외라 저장되지 않는다
        return ApiResponse.ok(cache.get(staff.shopId(), "customerStats", from + "|" + to, () -> customerStatsService.stats(staff.shopId(), from, to)));
    }
}
