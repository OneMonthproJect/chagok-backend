package com.wanted.chagok.screen.target.controller;

import com.wanted.chagok.global.auth.CurrentStaff;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.response.ApiResponse;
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

    public BriefingController(BriefingService briefingService) {
        this.briefingService = briefingService;
    }

    @GetMapping("/api/insights/briefing")
    public ApiResponse<BriefingResponse> briefing(@CurrentStaff LoginStaff staff) {
        return ApiResponse.ok(briefingService.getBriefing(staff.shopId()));
    }
}
