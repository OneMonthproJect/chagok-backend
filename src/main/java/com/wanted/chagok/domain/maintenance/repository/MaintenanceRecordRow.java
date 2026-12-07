package com.wanted.chagok.domain.maintenance.repository;

import com.wanted.chagok.domain.maintenance.entity.RecordType;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** {@link MaintenanceRecordRepository#findRowsByVehicleIds}의 한 행(정비 기록에서 읽기 화면에 필요한 칸만). */
public record MaintenanceRecordRow(long id, long vehicleId, long serviceItemId, LocalDate recordDate, Integer mileage,
                                   RecordType recordType, LocalDateTime createdAt, String memo, String inspectResult) {
}
