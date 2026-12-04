package com.wanted.chagok.screen.lifecycle.controller;

import com.wanted.chagok.global.auth.CurrentStaff;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.response.ApiResponse;
import com.wanted.chagok.global.web.PageLimit;
import com.wanted.chagok.global.web.SortSpec;
import com.wanted.chagok.screen.lifecycle.dto.AnonymizeResponse;
import com.wanted.chagok.screen.lifecycle.dto.RetentionDueResponse;
import com.wanted.chagok.screen.lifecycle.service.RetentionService;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * API 48·49 보관 기간 경과 고객 목록·익명화 (08 8.4, F-CUS-11). 사장만이다: 정비사 403은 {@code SecurityConfig}의 경로 규칙이 먼저
 * 막고, 서비스 관리자는 {@code /api/**} 규칙이 막는다(X16). 정비소는 토큰의 {@code shopId}로만 정한다(X8). 49는 요청 본문이 없다.
 */
@RestController
public class RetentionController {

    private final RetentionService retentionService;

    public RetentionController(RetentionService retentionService) {
        this.retentionService = retentionService;
    }

    @GetMapping("/api/customers/retention-due")
    public ApiResponse<RetentionDueResponse> list(@CurrentStaff LoginStaff staff,
                                                  @RequestParam(required = false)
                                                  @Size(max = 50, message = "50자 이하로 입력해 주세요.") String q,
                                                  @RequestParam(required = false) Integer page,
                                                  @RequestParam(required = false) Integer size,
                                                  @RequestParam(required = false) String sort) {
        return ApiResponse.ok(retentionService.list(staff.shopId(), q, PageLimit.of(page, size),
            SortSpec.parse(sort, RetentionService.SORTS, RetentionService.DEFAULT_SORT)));
    }

    @PostMapping("/api/customers/{customerId}/anonymize")
    public ApiResponse<AnonymizeResponse> anonymize(@CurrentStaff LoginStaff staff, @PathVariable long customerId) {
        return ApiResponse.ok(retentionService.anonymize(staff.shopId(), staff.staffId(), customerId));
    }
}
