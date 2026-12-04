package com.wanted.chagok.domain.shop.dto;

import java.time.LocalDate;

/**
 * API 67 {@code today} (P2-E1 계약 1장): 서버가 오늘(서울) 요일·임시 휴무로 판정한 그날 운영시간. 휴무면 시각이 모두 null이고,
 * {@code closedType}이 {@code REGULAR}(정기 휴무)·{@code CLOSURE}(임시 휴무), 영업일이면 null이다(사용자 결정 2026-12-04 — 사유 없는
 * 임시 휴무와 정기 휴무를 사유 칸으로는 구분할 수 없어서). {@code closedReason}은 임시 휴무의 사유(없으면 null), 정기 휴무면 null. 시각은 {@code "HH:mm"}.
 */
public record ShopTodayResponse(LocalDate date, boolean closed, String closedType, String closedReason, String openTime,
                                String closeTime, String breakStart, String breakEnd) {

    public static final String REGULAR = "REGULAR";
    public static final String CLOSURE = "CLOSURE";
}
