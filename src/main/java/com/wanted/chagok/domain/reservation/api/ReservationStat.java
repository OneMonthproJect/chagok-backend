package com.wanted.chagok.domain.reservation.api;

import java.time.LocalDateTime;

/**
 * 운영 집계용 예약 한 줄 (P1-보완 04, API 57·58, chagok-docs#317 issuecomment-7344348004). 화면에 그대로 내보내지 않고 집계 재료로만 쓴다.
 *
 * @param status     예약 상태 이름(08 0.4: RESERVED·IN_PROGRESS·COMPLETED·CANCELED·NO_SHOW)
 * @param assigneeId 담당 정비사
 * @param createdAt  예약을 등록한 시각(연락 뒤 예약 판정에 쓴다)
 * @param canceledAt 취소 처리 시각(㉑ V5). 취소가 아니거나 V5 전 취소면 null
 */
public record ReservationStat(
    long reservationId,
    long vehicleId,
    LocalDateTime reservedAt,
    String status,
    long assigneeId,
    LocalDateTime createdAt,
    LocalDateTime canceledAt,
    String cancelReason,
    Long contactLogId,
    int slotCount
) {
    /** 소요 칸 1칸(V9 전 모양, 시험) */
    public ReservationStat(long reservationId, long vehicleId, LocalDateTime reservedAt, String status, long assigneeId,
                           LocalDateTime createdAt, LocalDateTime canceledAt, String cancelReason, Long contactLogId) {
        this(reservationId, vehicleId, reservedAt, status, assigneeId, createdAt, canceledAt, cancelReason, contactLogId, 1);
    }

    /** 취소 사유·연락 연결 없이(P2-E2 3단계 전 호출·시험) */
    public ReservationStat(long reservationId, long vehicleId, LocalDateTime reservedAt, String status, long assigneeId,
                           LocalDateTime createdAt, LocalDateTime canceledAt) {
        this(reservationId, vehicleId, reservedAt, status, assigneeId, createdAt, canceledAt, null, null);
    }

    /** 시험 편의(취소 시각 없음). 운영 코드는 10개 인자 정식 생성자(소요 칸 {@code slotCount} 포함)를 쓴다(ReservationService.toStat) */
    public ReservationStat(long reservationId, long vehicleId, LocalDateTime reservedAt, String status, long assigneeId,
                           LocalDateTime createdAt) {
        this(reservationId, vehicleId, reservedAt, status, assigneeId, createdAt, null);
    }

    public boolean canceled() {
        return "CANCELED".equals(status);
    }

    public boolean noShow() {
        return "NO_SHOW".equals(status);
    }
}
