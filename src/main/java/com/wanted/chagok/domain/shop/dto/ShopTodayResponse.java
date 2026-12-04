package com.wanted.chagok.domain.shop.dto;

import java.time.LocalDate;

/**
 * API 67 {@code today} (P2-E1 계약 1장): 서버가 오늘(서울) 요일·임시 휴무로 판정한 그날 운영시간. 휴무면 시각이 모두 null이고,
 * 임시 휴무면 {@code closedReason}이 그 사유(없으면 null), 정기 휴무면 null이다. 시각은 {@code "HH:mm"}.
 */
public record ShopTodayResponse(LocalDate date, boolean closed, String closedReason, String openTime, String closeTime,
                                String breakStart, String breakEnd) {
}
