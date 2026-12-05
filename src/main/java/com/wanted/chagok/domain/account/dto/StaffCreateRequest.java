package com.wanted.chagok.domain.account.dto;

import com.wanted.chagok.global.validation.LoginIdRule;
import com.wanted.chagok.global.validation.PasswordRule;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * API 26 요청 (08 8.1 26, D-60): 정비사 계정 발급. 신규 아이디 규칙({@link LoginIdRule}: 6~20자, 영문 소문자로 시작, 소문자·숫자·밑줄),
 * 이름은 앞뒤 공백을 뺀 1~50자(32 {@code owner.name}과 같음, 08 8.1 32 「26 {@code name}과 같음」), 임시 비밀번호는 비밀번호 규칙.
 * 이름이 비었거나 공백만이면 「필수 입력입니다.」 하나만 나간다. 임시 비밀번호는 발급자가 직접 만들어 넣는다. 원문은 {@code toString}에도 남기지 않는다.
 */
public record StaffCreateRequest(
        @NotNull(message = "필수 입력입니다.")
        @LoginIdRule
        String loginId,
        @NotBlank(message = "필수 입력입니다.")
        @Size(max = 50, message = "1~50자로 입력해 주세요.")
        String name,
        @NotNull(message = "필수 입력입니다.")
        @PasswordRule
        String temporaryPassword) {

    public StaffCreateRequest {
        name = name == null ? null : name.strip();
    }

    @Override
    public String toString() {
        return "StaffCreateRequest[loginId=" + loginId + ", name=" + name + ", temporaryPassword=***]";
    }
}
