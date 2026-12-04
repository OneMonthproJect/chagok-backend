package com.wanted.chagok.domain.maintenance.dto;

import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;

/**
 * 방문에 쓴 부품 한 줄의 요청 (API 12 {@code parts[]}·84 {@code parts[]}, chagok-docs#335 계약 2장 {@code UsageInput}).
 * 여기서는 필수만 본다. 출처 값·수량의 단위·범위·같은 {@code partId} 중복·소유·재고는 {@code part.api}가 확인한다.
 * {@code source}는 Java enum이 아니라 문자열이다 — 목록 밖 값이 역직렬화에서 실패하면 {@code fieldErrors}가 비기 때문이다.
 *
 * @param partId   그 정비소의 부품 (다른 정비소·없는 id는 404)
 * @param quantity 0보다 큰 수, 0 ~ 99,999.99, {@code EA}는 정수, {@code L}은 소수 둘째 자리까지. JSON 숫자(확정값 7)
 * @param source   {@code STOCK}(현재고를 줄임)·{@code EXTERNAL}·{@code CUSTOMER}
 */
public record UsageInput(
    @NotNull(message = "필수 입력입니다.")
    Long partId,
    @NotNull(message = "필수 입력입니다.")
    BigDecimal quantity,
    @NotNull(message = "필수 입력입니다.")
    String source
) {
}
