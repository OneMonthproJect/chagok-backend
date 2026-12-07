package com.wanted.chagok.screen.target.controller;

import com.wanted.chagok.global.auth.CurrentStaff;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.response.ApiResponse;
import com.wanted.chagok.global.web.ShopResponseCache;
import com.wanted.chagok.screen.target.dto.BriefingResponse;
import com.wanted.chagok.screen.target.service.BriefingService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * API 57 오늘 운영 브리핑 (P1-보완 04). 사장만 — {@code SecurityConfig}의 {@code /api/insights/**} OWNER 규칙(L3).
 * 정비소는 토큰의 {@code shopId}로만 정한다(X8).
 */
@RestController
public class BriefingController {

    private final BriefingService briefingService;
    private final ShopResponseCache cache;

    public BriefingController(BriefingService briefingService, ShopResponseCache cache) {
        this.briefingService = briefingService;
        this.cache = cache;
    }

    @GetMapping("/api/insights/briefing")
    public ApiResponse<BriefingResponse> briefing(@CurrentStaff LoginStaff staff) {
        // 권한(사장만)은 SecurityConfig가 이미 확인했다. 짧게 캐시하고 그 정비소에 쓰기가 오면 비운다(ShopResponseCache)
        return ApiResponse.ok(cache.get(staff.shopId(), "briefing", "", () -> briefingService.getBriefing(staff.shopId())));
    }
}
