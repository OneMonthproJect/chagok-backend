package com.wanted.chagok.screen.businesshours.dto;

import com.wanted.chagok.domain.shop.api.WeekdayHoursInput;
import java.util.List;

/**
 * API 70 요청 {@code { weekdays[7], version }} (P2-E1 계약 1장). 칸별 검증(30분 단위·시작 &lt; 종료·휴게 범위)은 shop 한 곳
 * ({@code ShopHoursEditor.saveHours})이 하고 {@code weekdays[i].closeTime} 같은 이름으로 돌려준다.
 */
public record BusinessHoursRequest(List<WeekdayHoursInput> weekdays, Integer version) {
}
