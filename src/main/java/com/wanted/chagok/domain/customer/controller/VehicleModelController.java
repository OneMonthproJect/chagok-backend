package com.wanted.chagok.domain.customer.controller;

import com.wanted.chagok.domain.customer.dto.VehicleModelListResponse;
import com.wanted.chagok.domain.customer.service.CustomerService;
import com.wanted.chagok.global.auth.CurrentStaff;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.response.ApiResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * API 61 우리 정비소 등록 차종 (P1-보완 02-2 A, chagok-docs#317 issuecomment-7364602686, PM 조건부 승인). 차종 칸 추천용 읽기 전용.
 * 정비소는 토큰의 {@code shopId}만 쓰고 요청 값은 받지 않는다(X8·X22). 권한은 {@code /api/**} 사장·정비사 규칙 그대로.
 * 차종 목록·대수를 로그에 남기지 않는다.
 */
@RestController
public class VehicleModelController {

    private final CustomerService customerService;

    public VehicleModelController(CustomerService customerService) {
        this.customerService = customerService;
    }

    @GetMapping("/api/vehicle-models")
    public ApiResponse<VehicleModelListResponse> list(@CurrentStaff LoginStaff staff) {
        return ApiResponse.ok(customerService.findVehicleModels(staff.shopId()));
    }
}
