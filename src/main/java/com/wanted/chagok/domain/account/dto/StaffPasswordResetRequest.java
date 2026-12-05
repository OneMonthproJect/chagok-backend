package com.wanted.chagok.domain.account.dto;

import com.wanted.chagok.global.validation.PasswordRule;
import jakarta.validation.constraints.NotNull;

/** API 51 정비사 임시 비밀번호 재발급 요청 (08 8.1 51): 사장이 비밀번호 규칙에 맞는 값을 직접 넣는다. {@code toString}에 비밀번호를 싣지 않는다. */
public record StaffPasswordResetRequest(
        @NotNull(message = "필수 입력입니다.")
        @PasswordRule
        String temporaryPassword) {

    @Override
    public String toString() {
        return "StaffPasswordResetRequest[temporaryPassword=***]";
    }
}
