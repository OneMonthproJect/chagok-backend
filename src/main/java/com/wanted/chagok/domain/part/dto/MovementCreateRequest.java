package com.wanted.chagok.domain.part.dto;

import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;

/**
 * 81 입출고 요청 (chagok-docs#335 계약 2장). {@code type}은 구매 입고·반품 입고·폐기·공급업체 반품·실사 조정 중 하나(문자열로 받아
 * 목록 밖이면 400 그 칸). {@code quantity}는 0보다 큰 값(실사 조정만 0 이상 — 센 수량), 부호는 {@code type}이 정한다.
 *
 * @param version 부품의 {@code version}. 서버 값과 다른 숫자는 409 {@code CONCURRENT_MODIFICATION}
 */
public record MovementCreateRequest(
    String type,
    BigDecimal quantity,
    String memo,
    @NotNull(message = "필수 입력입니다.")
    Integer version
) {
}
