package com.wanted.chagok.domain.part.dto;

import java.math.BigDecimal;

/**
 * 77 부품 등록 요청 (chagok-docs#335 계약 2·4장). 요청에 {@code shopId}가 없다 — 정비소는 토큰에서만 온다(08 0.1, X8).
 * 글자 칸 길이는 앞뒤 공백을 지운 뒤 재야 해서, 분류·단위는 목록 밖 값에 칸 문구를 주려고 문자열로 받아 서비스가 한 번에 검사한다.
 */
public record PartCreateRequest(
    String partNo,
    String name,
    String category,
    String manufacturer,
    String spec,
    String unit,
    BigDecimal initialQuantity,
    BigDecimal safetyQuantity,
    String location,
    String supplierName
) {
}
