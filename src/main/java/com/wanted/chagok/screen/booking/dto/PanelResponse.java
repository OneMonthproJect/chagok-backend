package com.wanted.chagok.screen.booking.dto;

import com.wanted.chagok.domain.cycle.api.BaseRecord;
import com.wanted.chagok.domain.cycle.api.CycleNote;
import com.wanted.chagok.domain.cycle.api.DueReason;
import com.wanted.chagok.domain.cycle.api.ItemStatus;
import com.wanted.chagok.domain.maintenance.api.VisitRef;
import com.wanted.chagok.domain.reservation.api.ReservationAssignee;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * API 17 예약 상세 패널 응답 (08 17번). 값만 담는다 — 업무 판단은 각 도메인과 {@code cycle}이 한다.
 *
 * <p>{@code reservation.assignee}는 P0-나머지부터 있다(08 17번 표). {@code recentVisits}는 11번의 방문 모양 그대로다.
 * {@code itemStatuses}는 10번을 주행거리 없이 부른 결과와 같은 값에 {@code highlighted}를 더한 것이고,
 * 순서는 정비 항목 {@code sortOrder} 순이다(D-63 B02). P0-나머지부터 항목마다 {@code lastDecline}·{@code lastCaution}도
 * 10번과 같은 값으로 붙는다(F-CYC-02, #110).
 */
public record PanelResponse(
    ReservationBlock reservation,
    CustomerBlock customer,
    VehicleBlock vehicle,
    List<VisitRef> recentVisits,
    long totalVisitCount,
    List<ItemStatusBlock> itemStatuses) {

    public record ReservationBlock(
        long reservationId,
        LocalDateTime reservedAt,
        String status,
        boolean needsAction,
        int version,
        Purpose purpose,
        ReservationAssignee assignee,
        int slotCount) {

        /** 소요 칸 1칸(V9 전 모양, 시험) */
        public ReservationBlock(long reservationId, LocalDateTime reservedAt, String status, boolean needsAction, int version,
                                Purpose purpose, ReservationAssignee assignee) {
            this(reservationId, reservedAt, status, needsAction, version, purpose, assignee, 1);
        }
    }

    public record Purpose(List<PurposeItem> items, boolean other, String memo) {
    }

    public record PurposeItem(long itemId, String name) {
    }

    /** phone은 P0-핵심에서 전체 번호다(D-40). consent는 고객 표의 동의 여부 그대로다. noShowCount는 최근 12개월 노쇼 횟수다(P2-B2a, 0 포함). */
    public record CustomerBlock(long customerId, String name, String phone, boolean consent, int noShowCount) {
    }

    public record VehicleBlock(long vehicleId, String plateNumber, String model, Integer modelYear,
                               Integer latestMileage) {
    }

    public record ItemStatusBlock(
        long itemId,
        String code,
        String name,
        ItemStatus status,
        DueReason dueReason,
        BaseRecord baseRecord,
        LocalDate nextDueDate,
        Integer nextDueMileage,
        CycleNote lastDecline,
        CycleNote lastCaution,
        boolean highlighted) {
    }
}
