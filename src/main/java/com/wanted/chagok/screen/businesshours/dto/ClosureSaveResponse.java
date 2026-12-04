package com.wanted.chagok.screen.businesshours.dto;

import java.time.LocalDate;
import java.util.List;

/** API 71 응답 {@code { date, reason, conflicts[], conflictCount }} (P2-E1 계약 1장, 제안 기본값 3 — 70과 같게). */
public record ClosureSaveResponse(LocalDate date, String reason, List<HoursConflict> conflicts, int conflictCount) {
}
