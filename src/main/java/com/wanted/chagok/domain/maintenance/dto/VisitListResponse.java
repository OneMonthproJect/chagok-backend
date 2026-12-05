package com.wanted.chagok.domain.maintenance.dto;

import com.wanted.chagok.domain.maintenance.api.VisitRef;
import java.util.List;

/**
 * API 11 응답 (08 11). {@code items[]}의 한 줄은 {@link VisitRef}와 같은 모양이라 그대로 쓴다.
 * 쪽 나누기와 {@code totalElements}는 방문 묶음 수 기준이다(기록 행 수가 아님, 외부 기록만 있는 묶음 포함).
 * {@code visitCount}는 차량 전체의 방문 횟수(외부 기록만 있는 방문 제외, 05 POL-45) — 17 {@code totalVisitCount}·
 * 05/07 {@code visitCount}와 같은 정의이고 쪽과 관계없다(chagok-docs#317 ⑳). 화면의 「방문 n회」는 이 값을 쓴다.
 * 필터(03-2)를 주면 {@code totalElements}·{@code totalPages}·{@code recordCount}는 필터에 맞는 결과 기준이고 {@code visitCount}는 그대로다.
 * {@code recordCount}는 필터에 맞는 기록 행 수(필터 없으면 차량 전체 기록 행 수, 외부 기록 포함).
 */
public record VisitListResponse(
    List<VisitRef> items,
    int page,
    int size,
    long totalElements,
    int totalPages,
    long visitCount,
    long recordCount
) {
}
