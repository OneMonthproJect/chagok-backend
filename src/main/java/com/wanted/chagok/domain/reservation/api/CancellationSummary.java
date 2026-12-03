package com.wanted.chagok.domain.reservation.api;

import java.util.Map;

/**
 * 취소 예약 집계 재료 (㉑ chagok-backend#224, API 58 {@code cancellations}, 계약 chagok-docs#317 issuecomment-7371208653).
 * 화면에 그대로 내보내지 않고 58이 비율을 더해 응답으로 옮긴다.
 *
 * @param withTime             취소 시각이 있는 취소 건수 — 아래 두 값은 이 건들만 센다
 * @param withoutTime          취소 시각이 없는(V5 전·시드) 취소 건수
 * @param rebookedWithin14Days 취소 시각부터 14일 안에 같은 차량에 새로 등록된 취소·노쇼 아닌 예약이 있는 취소 건수
 * @param leadTime             예약 날짜 − 취소 날짜 구간별 건수: {@code SAME_DAY}·{@code D1_2}·{@code D3_7}·{@code D8_PLUS} (늘 네 키)
 */
public record CancellationSummary(long withTime, long withoutTime, long rebookedWithin14Days, Map<String, Long> leadTime) {
}
