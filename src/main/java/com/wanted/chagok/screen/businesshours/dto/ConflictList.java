package com.wanted.chagok.screen.businesshours.dto;

import java.util.List;

/** 걸린 예약 앞 50건과 전체 수 (P2-E1 계약 1장 「최대 50건 + 전체 수 {@code conflictCount}」). */
public record ConflictList(List<HoursConflict> items, int count) {
}
