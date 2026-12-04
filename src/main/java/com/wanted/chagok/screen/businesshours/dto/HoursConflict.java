package com.wanted.chagok.screen.businesshours.dto;

import java.time.LocalDateTime;

/**
 * 새 운영시간·임시 휴무에 걸린 예약 하나 (P2-E1 계약 1장 {@code conflicts[]}). 오늘 이후 상태 「예약」(RESERVED)만이고, 예약은 자동 취소·변경하지
 * 않는다(안내만). {@code reason} = {@code OUTSIDE_HOURS}·{@code CLOSED_DAY}·{@code BREAK}·{@code CLOSURE}.
 */
public record HoursConflict(long reservationId, LocalDateTime reservedAt, long vehicleId, String plateNumber, String customerName,
                            String assigneeName, String reason) {
}
