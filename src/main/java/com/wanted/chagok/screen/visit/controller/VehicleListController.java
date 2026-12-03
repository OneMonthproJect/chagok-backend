package com.wanted.chagok.screen.visit.controller;

import com.wanted.chagok.global.auth.CurrentStaff;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.response.ApiResponse;
import com.wanted.chagok.global.web.PageLimit;
import com.wanted.chagok.global.web.SortSpec;
import com.wanted.chagok.screen.visit.dto.VehicleListResponse;
import com.wanted.chagok.screen.visit.service.VehicleListService;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 차량 목록 {@code GET /api/vehicles} (P2-E5 S-05 「차량」 보기, chagok-docs#335 규약 3장 — API 번호 ❓). 05와 같이 사장·정비사 모두 쓴다.
 * 정비소는 토큰의 {@code shopId}로만 정한다(X8). 차량 한 대의 조회·수정({@code /api/vehicles/{id}})은 {@code domain/customer}의 컨트롤러다.
 */
@RestController
public class VehicleListController {

    private final VehicleListService vehicleListService;

    public VehicleListController(VehicleListService vehicleListService) {
        this.vehicleListService = vehicleListService;
    }

    @GetMapping("/api/vehicles")
    public ApiResponse<VehicleListResponse> list(@CurrentStaff LoginStaff staff,
        @RequestParam(required = false) @Size(max = 50, message = "50자 이하로 입력해 주세요.") String q,
        @RequestParam(required = false) Integer page,
        @RequestParam(required = false) Integer size,
        @RequestParam(defaultValue = "false") boolean includeInactive,
        @RequestParam(required = false) String sort) {
        return ApiResponse.ok(vehicleListService.list(staff.shopId(), q, PageLimit.of(page, size), includeInactive,
            SortSpec.parse(sort, VehicleListService.SORTS, VehicleListService.DEFAULT_SORT)));
    }
}
