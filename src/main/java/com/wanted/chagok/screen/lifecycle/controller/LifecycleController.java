package com.wanted.chagok.screen.lifecycle.controller;

import com.wanted.chagok.global.auth.CurrentStaff;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.response.ApiResponse;
import com.wanted.chagok.screen.lifecycle.dto.CustomerStatusResponse;
import com.wanted.chagok.screen.lifecycle.dto.VehicleActiveResponse;
import com.wanted.chagok.screen.lifecycle.service.LifecycleService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * API 43~47 고객·차량 비활성화·활성화·삭제 (08 8.5, F-CUS-10). 사장만이다: 정비사 403은 {@code SecurityConfig}의 경로 규칙이
 * 먼저 막고, 서비스 관리자는 {@code /api/**} 규칙이 막는다(X16). 정비소는 토큰의 {@code shopId}로만 정한다(X8). 요청 본문은 없다.
 */
@RestController
public class LifecycleController {

    private final LifecycleService lifecycleService;

    public LifecycleController(LifecycleService lifecycleService) {
        this.lifecycleService = lifecycleService;
    }

    @PostMapping("/api/customers/{customerId}/deactivate")
    public ApiResponse<CustomerStatusResponse> deactivateCustomer(@CurrentStaff LoginStaff staff,
                                                                   @PathVariable long customerId) {
        return ApiResponse.ok(lifecycleService.deactivateCustomer(staff.shopId(), customerId));
    }

    @PostMapping("/api/customers/{customerId}/activate")
    public ApiResponse<CustomerStatusResponse> activateCustomer(@CurrentStaff LoginStaff staff,
                                                                 @PathVariable long customerId) {
        return ApiResponse.ok(lifecycleService.activateCustomer(staff.shopId(), customerId));
    }

    @DeleteMapping("/api/customers/{customerId}")
    public ApiResponse<Void> deleteCustomer(@CurrentStaff LoginStaff staff, @PathVariable long customerId) {
        lifecycleService.deleteCustomer(staff.shopId(), customerId);
        return ApiResponse.ok(null);
    }

    @PostMapping("/api/vehicles/{vehicleId}/deactivate")
    public ApiResponse<VehicleActiveResponse> deactivateVehicle(@CurrentStaff LoginStaff staff,
                                                                 @PathVariable long vehicleId) {
        return ApiResponse.ok(lifecycleService.deactivateVehicle(staff.shopId(), vehicleId));
    }

    @PostMapping("/api/vehicles/{vehicleId}/activate")
    public ApiResponse<VehicleActiveResponse> activateVehicle(@CurrentStaff LoginStaff staff,
                                                               @PathVariable long vehicleId) {
        return ApiResponse.ok(lifecycleService.activateVehicle(staff.shopId(), vehicleId));
    }
}
