package com.wanted.chagok.screen.businesshours.controller;

import com.wanted.chagok.global.auth.CurrentStaff;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.response.ApiResponse;
import com.wanted.chagok.screen.businesshours.dto.BusinessHoursRequest;
import com.wanted.chagok.screen.businesshours.dto.BusinessHoursSaveResponse;
import com.wanted.chagok.screen.businesshours.dto.ClosureRequest;
import com.wanted.chagok.screen.businesshours.dto.ClosureSaveResponse;
import com.wanted.chagok.screen.businesshours.service.BusinessHoursScreenService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * API 70 운영시간 저장·71 임시 휴무 추가 (P2-E1, 계약 chagok-docs#335 issuecomment-7382745373). 사장만(권한은 {@code SecurityConfig}).
 * 정비소는 토큰의 {@code shopId}만 쓴다(X8). 요청 받기·응답 변환만 하고 검증·저장은 shop, 걸린 예약 조립은 Service가 한다.
 */
@RestController
@RequestMapping("/api/shop")
public class BusinessHoursController {

    private final BusinessHoursScreenService service;

    public BusinessHoursController(BusinessHoursScreenService service) {
        this.service = service;
    }

    @PutMapping("/business-hours")
    public ApiResponse<BusinessHoursSaveResponse> saveHours(@CurrentStaff LoginStaff staff, @RequestBody BusinessHoursRequest request) {
        return ApiResponse.ok(service.saveHours(staff, request));
    }

    @PostMapping("/closures")
    public ApiResponse<ClosureSaveResponse> addClosure(@CurrentStaff LoginStaff staff, @RequestBody ClosureRequest request) {
        return ApiResponse.ok(service.addClosure(staff, request));
    }
}
