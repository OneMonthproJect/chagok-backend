package com.wanted.chagok.screen.admin.controller;

import com.wanted.chagok.global.auth.LoginAdmin;
import com.wanted.chagok.global.response.ApiResponse;
import com.wanted.chagok.screen.admin.dto.ShopOpenRequest;
import com.wanted.chagok.screen.admin.dto.ShopOpenResponse;
import com.wanted.chagok.screen.admin.service.ShopOpenService;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * API 32 정비소 개설 + 사장 계정 발급 (08 8.1 32, F-ADM-01). 서비스 관리자만이다 — 사장·정비사 403(X18)은 {@code SecurityConfig}의
 * {@code /api/admin/**} 규칙이 막는다. 요청 받기·{@code @Valid}·응답 변환만 하고 세 도메인을 잇는 일은 Service가 한다.
 */
@RestController
@RequestMapping("/api/admin/shops")
public class ShopOpenController {

    private final ShopOpenService shopOpenService;

    public ShopOpenController(ShopOpenService shopOpenService) {
        this.shopOpenService = shopOpenService;
    }

    // /api/admin/**는 ADMIN 토큰만 통과하므로 principal은 항상 LoginAdmin이다. 다른 타입이면 null이 아니라 오류를 낸다
    @PostMapping
    public ApiResponse<ShopOpenResponse> open(@AuthenticationPrincipal(errorOnInvalidType = true) LoginAdmin admin,
                                              @Valid @RequestBody ShopOpenRequest request) {
        return ApiResponse.ok(shopOpenService.open(admin.adminId(), request));
    }
}
