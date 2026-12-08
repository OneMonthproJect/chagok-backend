package com.wanted.chagok.screen.visit.controller;

import com.wanted.chagok.global.auth.CurrentStaff;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.response.ApiResponse;
import com.wanted.chagok.screen.visit.dto.ConsentHistoryResponse;
import com.wanted.chagok.screen.visit.service.ConsentHistoryService;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** API 66 고객 동의 이력 (P2-B5). 사장·정비사, 최신순. 정비소는 토큰의 {@code shopId}로만 정한다. */
@RestController
@RequestMapping("/api/customers")
public class ConsentHistoryController {

    private final ConsentHistoryService service;

    public ConsentHistoryController(ConsentHistoryService service) {
        this.service = service;
    }

    @GetMapping("/{customerId}/consent-history")
    public ApiResponse<List<ConsentHistoryResponse>> find(@CurrentStaff LoginStaff staff, @PathVariable long customerId) {
        return ApiResponse.ok(service.find(staff.shopId(), customerId));
    }
}
