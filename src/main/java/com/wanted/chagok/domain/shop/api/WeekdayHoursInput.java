package com.wanted.chagok.domain.shop.api;

/**
 * API 70 요청의 요일 하나 (P2-E1 계약 1장). 시각은 {@code "HH:mm"} 문자열로 받아 칸별 오류를 돌려준다(형식 검증은 shop 한 곳,
 * {@code ShopHoursService}). 휴무({@code closed = true})면 시각은 보지 않고 모두 비운다.
 */
public record WeekdayHoursInput(String weekday, Boolean closed, String openTime, String closeTime, String breakStart,
                                String breakEnd) {
}
