package com.wanted.chagok.domain.account.dto;

import com.wanted.chagok.global.validation.PasswordRule;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * API 26 요청 (08 8.1 26, D-60): 정비사 계정 발급. 신규 아이디 규칙 6~20자 {@code ^[a-z][a-z0-9_]{5,19}$}(영문 소문자로 시작, 소문자·숫자·밑줄),
 * 이름 1~50자, 임시 비밀번호는 비밀번호 규칙. 임시 비밀번호는 발급자가 직접 만들어 넣는다. 원문은 {@code toString}에도 남기지 않는다.
 */
public record StaffCreateRequest(
        @NotNull(message = "필수 입력입니다.")
        @Pattern(regexp = "^[a-z][a-z0-9_]{5,19}$", message = "6~20자, 영문 소문자로 시작하고 소문자·숫자·밑줄만 쓸 수 있습니다.")
        String loginId,
        @NotNull(message = "필수 입력입니다.")
        @Size(min = 1, max = 50, message = "1~50자로 입력해 주세요.")
        String name,
        @NotNull(message = "필수 입력입니다.")
        @PasswordRule
        String temporaryPassword) {

    @Override
    public String toString() {
        return "StaffCreateRequest[loginId=" + loginId + ", name=" + name + ", temporaryPassword=***]";
    }
}
