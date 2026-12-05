package com.wanted.chagok.domain.part.dto;

import jakarta.validation.constraints.NotNull;

/**
 * 79 사용 안 함·80 다시 쓰기 요청 (chagok-docs#335 계약 2장). 빠지면 400, 숫자가 아니면 JSON 읽기 단계에서 400,
 * 서버 값과 다른 숫자는 409 {@code CONCURRENT_MODIFICATION}(18과 같음).
 */
public record PartVersionRequest(
    @NotNull(message = "필수 입력입니다.")
    Integer version
) {
}
