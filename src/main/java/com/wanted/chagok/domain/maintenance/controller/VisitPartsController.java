package com.wanted.chagok.domain.maintenance.controller;

import com.wanted.chagok.domain.maintenance.dto.VisitPartsRequest;
import com.wanted.chagok.domain.maintenance.dto.VisitPartsResponse;
import com.wanted.chagok.domain.maintenance.service.MaintenanceService;
import com.wanted.chagok.global.auth.CurrentStaff;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.response.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * API 83 방문에 쓴 부품 조회·API 84 사용 부품 전체 교체 (chagok-docs#335 P2-E4 계약 2·3장). 정비소는 토큰의 {@code shopId}로만 정한다.
 * 역할은 사장·정비사이고(서비스 관리자 403, {@code SecurityConfig}의 {@code /api/**} 규칙), 정비사의 84는 그 방문 담당·방문일 기준 3일 이내만
 * 서비스가 판정한다(37과 같은 규칙, {@code MaintenanceEditRule}). 재고 계산은 {@code part.api}가 한다.
 */
@RestController
@RequestMapping("/api/vehicles/{vehicleId}/visits/{visitKey}/parts")
public class VisitPartsController {

    private final MaintenanceService maintenanceService;

    public VisitPartsController(MaintenanceService maintenanceService) {
        this.maintenanceService = maintenanceService;
    }

    @GetMapping
    public ApiResponse<VisitPartsResponse> get(@CurrentStaff LoginStaff staff, @PathVariable long vehicleId,
        @PathVariable String visitKey) {
        return ApiResponse.ok(maintenanceService.getVisitParts(staff.shopId(), vehicleId, visitKey));
    }

    @PutMapping
    public ApiResponse<VisitPartsResponse> replace(@CurrentStaff LoginStaff staff, @PathVariable long vehicleId,
        @PathVariable String visitKey, @Valid @RequestBody VisitPartsRequest request) {
        return ApiResponse.ok(maintenanceService.replaceVisitParts(staff, vehicleId, visitKey, request));
    }
}
