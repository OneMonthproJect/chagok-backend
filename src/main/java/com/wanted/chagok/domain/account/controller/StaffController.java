package com.wanted.chagok.domain.account.controller;

import com.wanted.chagok.domain.account.dto.AssigneeListResponse;
import com.wanted.chagok.domain.account.dto.StaffCreateRequest;
import com.wanted.chagok.domain.account.dto.StaffCreateResponse;
import com.wanted.chagok.domain.account.dto.StaffListItem;
import com.wanted.chagok.domain.account.dto.StaffPasswordResetRequest;
import com.wanted.chagok.domain.account.service.AccountService;
import com.wanted.chagok.domain.account.service.StaffService;
import com.wanted.chagok.global.auth.CurrentStaff;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.response.ApiResponse;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 정비사 계정: API 36 담당 후보(사장·정비사, 08 7.1, F-RSV-01·06), 25 목록·26 발급·51 임시 비밀번호 재발급(사장만, 08 8.1, F-STF-01).
 * 서비스 관리자 토큰은 403이고 사장 전용 판정은 {@code SecurityConfig}의 URL 규칙 한 곳이 본다. 정비소는 요청 값이 아니라 토큰의
 * shopId로만 정한다. 요청 받기·{@code @Valid}·응답 변환만 하고 업무 판단은 Service가 한다.
 */
@RestController
@RequestMapping("/api/staff")
public class StaffController {

    private final StaffService staffService;
    private final AccountService accountService;

    public StaffController(StaffService staffService, AccountService accountService) {
        this.staffService = staffService;
        this.accountService = accountService;
    }

    @GetMapping("/assignees")
    public ApiResponse<AssigneeListResponse> assignees(@CurrentStaff LoginStaff staff) {
        return ApiResponse.ok(AssigneeListResponse.from(staffService.findAssignees(staff.shopId())));
    }

    @GetMapping
    public ApiResponse<List<StaffListItem>> list(@CurrentStaff LoginStaff staff) {
        return ApiResponse.ok(staffService.findStaff(staff.shopId()));
    }

    @PostMapping
    public ApiResponse<StaffCreateResponse> create(@CurrentStaff LoginStaff staff, @Valid @RequestBody StaffCreateRequest request) {
        return ApiResponse.ok(accountService.registerMechanic(staff, request));
    }

    @PostMapping("/{staffId}/password-reset")
    public ApiResponse<Void> resetPassword(@CurrentStaff LoginStaff staff, @PathVariable long staffId,
                                           @Valid @RequestBody StaffPasswordResetRequest request) {
        accountService.resetMechanicPassword(staff, staffId, request);
        return ApiResponse.ok(null);
    }
}
