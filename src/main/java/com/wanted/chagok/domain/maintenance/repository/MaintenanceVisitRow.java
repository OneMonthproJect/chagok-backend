package com.wanted.chagok.domain.maintenance.repository;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * {@link MaintenanceRecordRepository#findVisitRows}의 한 행 = 방문 한 건. {@code visitDate}가 null이면 외부 기록만 있는 방문이다.
 * {@code savedAt}·{@code lastRecordId}는 같은 날 방문끼리의 정렬 기준(08 11).
 */
public record MaintenanceVisitRow(long vehicleId, LocalDate visitDate, LocalDateTime savedAt, long lastRecordId) {
}
