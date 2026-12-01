package com.wanted.chagok.screen.lifecycle.controller;

import com.wanted.chagok.global.auth.CurrentStaff;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.response.ApiResponse;
import com.wanted.chagok.screen.lifecycle.dto.StaffDeactivateResponse;
import com.wanted.chagok.screen.lifecycle.service.StaffLifecycleService;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** API 50 정비사 비활성화 (08 50). 요청 본문이 없다. 정비소는 토큰의 {@code shopId}로만 정하고, 사장 전용 규칙은 SecurityConfig가 본다. */
@RestController
@RequestMapping("/api/staff")
public class StaffLifecycleController {

    private final StaffLifecycleService staffLifecycleService;

    public StaffLifecycleController(StaffLifecycleService staffLifecycleService) {
        this.staffLifecycleService = staffLifecycleService;
    }

    @PostMapping("/{staffId}/deactivate")
    public ApiResponse<StaffDeactivateResponse> deactivate(@CurrentStaff LoginStaff staff, @PathVariable long staffId) {
        return ApiResponse.ok(staffLifecycleService.deactivate(staff.shopId(), staffId));
    }
}
