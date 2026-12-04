package com.wanted.chagok.domain.contact.dto;

import jakarta.validation.constraints.NotNull;

/**
 * API 63 요청. 본문 규칙(1~500자·{@code {차량목록}} 필수·모르는 변수 금지)은 service가 본다. 정비소·계정은 토큰에서만 온다.
 * 행이 아직 없을 때 첫 저장은 {@code version = 0}을 보낸다.
 */
public record MessageTemplateUpdateRequest(
        @NotNull(message = "필수 입력입니다.")
        String body,
        @NotNull(message = "필수 입력입니다.")
        Integer version) {
}
