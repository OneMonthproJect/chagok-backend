package com.wanted.chagok.screen.businesshours.dto;

import java.time.LocalDate;

/** API 71 요청 {@code { date, reason? }} (P2-E1 계약 1장). 날짜·사유 검증은 shop 한 곳({@code ShopHoursEditor.addClosure}). */
public record ClosureRequest(LocalDate date, String reason) {
}
