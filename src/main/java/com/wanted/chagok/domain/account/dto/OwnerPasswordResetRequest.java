package com.wanted.chagok.domain.account.dto;

import com.wanted.chagok.global.validation.PasswordRule;
import jakarta.validation.constraints.NotNull;

/**
 * API 35 사장 임시 비밀번호 재발급 요청 (08 8.1 35). 서비스 관리자가 비밀번호 규칙에 맞는 값을 직접 만들어 넣는다(자동 생성·이메일·SMS 없음,
 * D-60). {@code toString}에 비밀번호를 싣지 않는다.
 */
public record OwnerPasswordResetRequest(
        @NotNull(message = "필수 입력입니다.")
        @PasswordRule
        String temporaryPassword) {

    @Override
    public String toString() {
        return "OwnerPasswordResetRequest[temporaryPassword=***]";
    }
}
