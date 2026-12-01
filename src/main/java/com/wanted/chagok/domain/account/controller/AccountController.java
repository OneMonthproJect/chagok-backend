package com.wanted.chagok.domain.account.controller;

import com.wanted.chagok.domain.account.dto.OwnerPasswordResetRequest;
import com.wanted.chagok.domain.account.dto.PasswordChangeRequest;
import com.wanted.chagok.domain.account.dto.TermsAgreementRequest;
import com.wanted.chagok.domain.account.dto.TermsAgreementResponse;
import com.wanted.chagok.domain.account.service.AccountService;
import com.wanted.chagok.global.auth.CurrentStaff;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.response.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * API 24 내 비밀번호 변경, 52 약관 동의, 35 사장 임시 비밀번호 재발급 (08 8.1). 요청 받기·{@code @Valid}·응답 변환만 하고 업무 판단은
 * {@link AccountService}가 한다. 24는 사장·정비사, 52는 사장만, 35는 서비스 관리자만이며 권한은 {@code SecurityConfig}의 URL 규칙 한 곳이
 * 본다. 35는 경로가 {@code /api/admin/shops/**}지만 {@code staff}를 바꾸므로 account가 맡는다 (chagok-backend#151 30-a).
 */
@RestController
@RequestMapping("/api")
public class AccountController {

    private final AccountService accountService;

    public AccountController(AccountService accountService) {
        this.accountService = accountService;
    }

    @PostMapping("/me/password")
    public ApiResponse<Void> changePassword(@CurrentStaff LoginStaff staff,
                                            @Valid @RequestBody PasswordChangeRequest request) {
        accountService.changeMyPassword(staff, request);
        return ApiResponse.ok(null);
    }

    @PostMapping("/me/terms-agreement")
    public ApiResponse<TermsAgreementResponse> agreeTerms(@CurrentStaff LoginStaff staff,
                                                          @Valid @RequestBody TermsAgreementRequest request) {
        return ApiResponse.ok(accountService.agreeTerms(staff, request));
    }

    @PostMapping("/admin/shops/{shopId}/owner-password-reset")
    public ApiResponse<Void> resetOwnerPassword(@PathVariable long shopId,
                                                @Valid @RequestBody OwnerPasswordResetRequest request) {
        accountService.resetOwnerPassword(shopId, request);
        return ApiResponse.ok(null);
    }
}
