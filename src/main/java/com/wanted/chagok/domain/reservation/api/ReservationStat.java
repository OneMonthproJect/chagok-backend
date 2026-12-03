package com.wanted.chagok.domain.reservation.api;

import java.time.LocalDateTime;

/**
 * 운영 집계용 예약 한 줄 (P1-보완 04, API 57·58, chagok-docs#317 issuecomment-7344348004). 화면에 그대로 내보내지 않고 집계 재료로만 쓴다.
 *
 * @param status     예약 상태 이름(08 0.4: RESERVED·IN_PROGRESS·COMPLETED·CANCELED·NO_SHOW)
 * @param assigneeId 담당 정비사
 * @param createdAt  예약을 등록한 시각(연락 뒤 예약 판정에 쓴다)
 */
public record ReservationStat(
    long reservationId,
    long vehicleId,
    LocalDateTime reservedAt,
    String status,
    long assigneeId,
    LocalDateTime createdAt
) {

    public boolean canceled() {
        return "CANCELED".equals(status);
    }

    public boolean noShow() {
        return "NO_SHOW".equals(status);
    }
}
