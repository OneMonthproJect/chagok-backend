package com.wanted.chagok.domain.part.api;

import java.math.BigDecimal;

/**
 * 방문에 쓴 부품 한 줄 (chagok-docs#335 계약 2장 {@code Usage} = {@code UsageInput} + {@code partNo}·{@code name}·{@code unit}).
 * 수량은 {@code 12}·{@code 3.5}처럼 뒤쪽 0을 뺀 값이다(JSON 숫자, 확정값 7).
 *
 * @param unit   {@code EA}·{@code L}
 * @param source {@code STOCK}·{@code EXTERNAL}·{@code CUSTOMER}
 */
public record PartUsageRef(long partId, String partNo, String name, String unit, BigDecimal quantity, String source) {
}
