package com.wanted.chagok.domain.account.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * API 52 서비스 이용약관 동의 요청 (08 8.1 52). 요청 자체가 동의라 체크박스 상태는 보내지 않는다. {@code termsVersion}은 03이 준
 * 서버의 현재 약관 버전과 같아야 한다 — 다르면 service가 400 {@code INVALID_INPUT}(화면은 03을 다시 불러 최신 버전을 보여 준다).
 */
public record TermsAgreementRequest(
        @NotBlank(message = "필수 입력입니다.")
        @Size(max = 20, message = "20자 이하로 입력해 주세요.")
        String termsVersion) {
}
