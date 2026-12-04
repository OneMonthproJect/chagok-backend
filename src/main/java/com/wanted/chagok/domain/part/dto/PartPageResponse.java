package com.wanted.chagok.domain.part.dto;

import java.util.List;

/**
 * 75·82 쪽 나누기 응답 (08 0.1·0.2). 범위 밖 쪽은 빈 {@code items}이고 {@code page}는 요청 값 그대로다 — P2-E5 공통 목록 규약(범위 밖 쪽
 * 서버 맞춤·{@code totalAll})은 1단계에서 따르지 않는다(chagok-docs#335 issuecomment-7397530498).
 */
public record PartPageResponse<T>(List<T> items, int page, int size, long totalElements, int totalPages) {
}
