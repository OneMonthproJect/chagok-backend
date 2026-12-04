package com.wanted.chagok.domain.reservation.dto;

import jakarta.validation.constraints.NotNull;

/**
 * API 20 취소 요청 (08 20번). {@code version}은 18과 같고, P2-E2 3단계부터 취소 사유를 고를 수 있다(선택, POL-100 개정).
 *
 * @param version      04·15·17 응답의 {@code version}
 * @param cancelReason {@code CUSTOMER_SCHEDULE}·{@code DONE_ELSEWHERE}·{@code NOT_NEEDED}·{@code SHOP_SCHEDULE}·{@code OTHER} 또는 없음.
 *                     모르는 값은 400 {@code field cancelReason}
 */
public record ReservationCancelRequest(
        @NotNull(message = "필수 입력입니다.")
        Integer version,
        String cancelReason) {
}
