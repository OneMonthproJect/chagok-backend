package com.wanted.chagok.domain.part.api;

import java.math.BigDecimal;

/**
 * 방문에 쓴 부품 한 줄의 입력 (chagok-docs#335 계약 2장 {@code UsageInput}). 12 {@code parts}·84가 보낸 값 그대로다.
 * 형식 검사(출처 값, 수량 단위·범위, 같은 {@code partId} 중복)와 소유 확인은 {@link PartUsageWriter}가 한다.
 *
 * @param source {@code STOCK}(정비소 재고, 현재고를 줄임)·{@code EXTERNAL}(외부 구매)·{@code CUSTOMER}(고객 지참). 문자열로 받아
 *               목록 밖이면 400 {@code parts[i].source}로 알린다(Java enum으로 받으면 역직렬화 실패로 fieldErrors가 빈다)
 */
public record PartUsageInput(Long partId, BigDecimal quantity, String source) {
}
