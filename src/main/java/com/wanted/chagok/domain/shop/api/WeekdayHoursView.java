package com.wanted.chagok.domain.shop.api;

/**
 * 요일 하나의 운영시간 (P2-E1 계약 1장 {@code weekdays[i]}). 시각은 {@code "HH:mm"}, 휴무면 시각이 모두 null, 휴게 없음이면 휴게 두 칸 null.
 *
 * @param weekday {@code MONDAY}~{@code SUNDAY}
 */
public record WeekdayHoursView(String weekday, boolean closed, String openTime, String closeTime, String breakStart,
                               String breakEnd) {
}
