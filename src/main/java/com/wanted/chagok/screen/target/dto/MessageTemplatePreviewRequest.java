package com.wanted.chagok.screen.target.dto;

import jakarta.validation.constraints.NotNull;

/** API 65 요청: 저장하지 않은 본문으로 미리 보기. 규칙은 저장(63)과 같고 service가 본다. 정비소는 토큰에서만 온다. */
public record MessageTemplatePreviewRequest(
        @NotNull(message = "필수 입력입니다.")
        String type,
        @NotNull(message = "필수 입력입니다.")
        String body) {
}
