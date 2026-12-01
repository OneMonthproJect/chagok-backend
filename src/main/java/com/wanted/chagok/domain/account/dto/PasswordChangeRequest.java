package com.wanted.chagok.domain.account.dto;

import com.wanted.chagok.global.validation.PasswordRule;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * API 24 내 비밀번호 변경 요청 (08 8.1 24). 현재 비밀번호는 1~100자(조합 규칙 없음, 01과 같음), 새 비밀번호는 비밀번호 규칙이다.
 * 틀린 현재 비밀번호는 형식 오류가 아니라 service가 400 {@code INVALID_INPUT} + {@code fieldErrors[currentPassword]}로 답한다(401이 아님 —
 * 화면이 로그아웃되지 않게). 새 비밀번호 확인 칸은 화면에만 있다.
 *
 * <p>{@code toString}에 비밀번호를 싣지 않는다 — 로그·예외 메시지로 새지 않게 한다.
 */
public record PasswordChangeRequest(
        @NotNull(message = "필수 입력입니다.")
        @Size(min = 1, max = 100, message = "1~100자로 입력해 주세요.")
        String currentPassword,
        @NotNull(message = "필수 입력입니다.")
        @PasswordRule
        String newPassword) {

    @Override
    public String toString() {
        return "PasswordChangeRequest[currentPassword=***, newPassword=***]";
    }
}
