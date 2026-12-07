package com.wanted.chagok.domain.shop.controller;

import com.wanted.chagok.domain.shop.dto.ShopInfoResponse;
import com.wanted.chagok.domain.shop.dto.ShopInfoUpdateRequest;
import com.wanted.chagok.domain.shop.dto.ShopListItem;
import com.wanted.chagok.domain.shop.dto.ShopStatusResponse;
import com.wanted.chagok.domain.shop.service.ShopService;
import com.wanted.chagok.global.auth.LoginAdmin;
import com.wanted.chagok.global.response.ApiResponse;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 서비스 관리자의 정비소 관리: API 31 목록, 33 정지, 34 재개 (08 8.1, F-ADM-01·02), 53 정보 조회·54 정보 수정 (chagok-docs#301, D-70 예외
 * chagok-docs#296). 서비스 관리자만 부르며 권한은 {@code SecurityConfig}의 {@code /api/admin/**} 규칙 한 곳이 본다(사장·정비사 403, X18).
 * 서비스 관리자는 정비소에 속하지 않으므로 정비소 소유 확인({@code getOwned})이 없다. 요청 받기·응답 변환만 하고 업무 판단은 Service·Entity가 한다.
 */
@RestController
@RequestMapping("/api/admin/shops")
public class ShopAdminController {

    private final ShopService shopService;

    public ShopAdminController(ShopService shopService) {
        this.shopService = shopService;
    }

    @GetMapping
    public ApiResponse<List<ShopListItem>> list() {
        return ApiResponse.ok(shopService.findAll());
    }

    @GetMapping("/{shopId}")
    public ApiResponse<ShopInfoResponse> info(@PathVariable long shopId) {
        return ApiResponse.ok(shopService.findInfo(shopId));
    }

    @PatchMapping("/{shopId}")
    public ApiResponse<ShopInfoResponse> updateInfo(@AuthenticationPrincipal(errorOnInvalidType = true) LoginAdmin admin,
                                                    @PathVariable long shopId, @Valid @RequestBody ShopInfoUpdateRequest request) {
        return ApiResponse.ok(shopService.updateInfo(admin.adminId(), shopId, request));
    }

    @PostMapping("/{shopId}/suspend")
    public ApiResponse<ShopStatusResponse> suspend(@PathVariable long shopId) {
        return ApiResponse.ok(shopService.suspend(shopId));
    }

    @PostMapping("/{shopId}/resume")
    public ApiResponse<ShopStatusResponse> resume(@PathVariable long shopId) {
        return ApiResponse.ok(shopService.resume(shopId));
    }
}
