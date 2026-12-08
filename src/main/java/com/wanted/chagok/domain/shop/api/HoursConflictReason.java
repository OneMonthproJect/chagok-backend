package com.wanted.chagok.domain.shop.api;

/**
 * 예약 일시가 운영시간에 걸리는 이유 (P2-E1 계약 1장 {@code conflicts[].reason}, 2장 16·19 {@code details.reason}).
 * 한 시각이 여러 이유에 걸리면 위에서부터 하나만 쓴다: 임시 휴무 → 정기 휴무 → 영업시간 밖 → 휴게.
 */
public enum HoursConflictReason {
    CLOSURE,
    CLOSED_DAY,
    OUTSIDE_HOURS,
    BREAK
}
