package com.wanted.chagok.domain.maintenance.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * API 84 요청 (chagok-docs#335 계약 2장): 그 방문의 사용 부품 <b>전체</b>. 빈 목록은 모두 지우는 것이다(STOCK분은 재고로 돌아온다).
 * 0~20개(08 0.1 입력 상한, D-84). 목록 자체를 빼면 400이다.
 */
public record VisitPartsRequest(
    @NotNull(message = "필수 입력입니다.")
    @Size(max = 20, message = "20개 이하로 넣어 주세요.")
    @Valid
    List<@NotNull(message = "필수 입력입니다.") @Valid UsageInput> parts
) {
}
