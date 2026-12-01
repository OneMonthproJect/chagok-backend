package com.wanted.chagok.screen.lifecycle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.wanted.chagok.domain.account.api.StaffAccountManager;
import com.wanted.chagok.domain.account.api.StaffAccountManager.StaffTarget;
import com.wanted.chagok.domain.reservation.api.ReservationReader;
import com.wanted.chagok.domain.reservation.api.ReservationRef;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.screen.lifecycle.dto.StaffDeactivateResponse;
import com.wanted.chagok.screen.lifecycle.service.StaffLifecycleService;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

/** API 50 정비사 비활성화의 판정 순서 (K10, D-74). 잠금 → 담당 유효 예약 확인 → 비활성화. DB 없음. */
class StaffLifecycleServiceTest {

    private final StaffAccountManager accounts = mock(StaffAccountManager.class);
    private final ReservationReader reservations = mock(ReservationReader.class);
    private final StaffLifecycleService service = new StaffLifecycleService(accounts, reservations);

    @Test
    @DisplayName("K10: 담당 유효 예약이 없으면 잠그고 확인한 뒤 비활성화한다")
    void deactivatesWhenNoActiveReservation() {
        when(accounts.lockForDeactivation(1L, 2L)).thenReturn(new StaffTarget(2, true));
        when(reservations.findEarliestActiveByAssignee(1L, 2L)).thenReturn(Optional.empty());

        assertThat(service.deactivate(1L, 2L)).isEqualTo(new StaffDeactivateResponse(2, false));

        InOrder order = inOrder(accounts, reservations);
        order.verify(accounts).lockForDeactivation(1L, 2L);
        order.verify(reservations).findEarliestActiveByAssignee(1L, 2L);
        order.verify(accounts).deactivate(1L, 2L);
    }

    @Test
    @DisplayName("K10: 담당 유효 예약이 있으면 409 HAS_ACTIVE_RESERVATION + 가장 이른 예약 번호, 비활성화하지 않는다")
    void blockedByActiveReservation() {
        when(accounts.lockForDeactivation(1L, 2L)).thenReturn(new StaffTarget(2, true));
        when(reservations.findEarliestActiveByAssignee(1L, 2L))
            .thenReturn(Optional.of(new ReservationRef(77, 5, LocalDateTime.of(2026, 12, 1, 10, 0))));

        assertThatThrownBy(() -> service.deactivate(1L, 2L))
            .isInstanceOfSatisfying(BusinessException.class, e -> {
                assertThat(e.code()).isEqualTo(ErrorCode.HAS_ACTIVE_RESERVATION);
                assertThat(e.details()).isEqualTo(Map.of("reservationId", 77L));
            });
        verify(accounts, never()).deactivate(anyLong(), anyLong());
    }

    @Test
    @DisplayName("이미 비활성인 정비사는 409 INVALID_STATUS_TRANSITION, 예약 확인도 쓰기도 없다(K19, 멱등 아님)")
    void alreadyInactiveIsConflict() {
        when(accounts.lockForDeactivation(1L, 2L)).thenReturn(new StaffTarget(2, false));

        assertThatThrownBy(() -> service.deactivate(1L, 2L))
            .isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_STATUS_TRANSITION));

        verify(reservations, never()).findEarliestActiveByAssignee(anyLong(), anyLong());
        verify(accounts, never()).deactivate(anyLong(), anyLong());
    }

    @Test
    @DisplayName("잠금 단계의 404·400은 그대로 나가고 예약 확인으로 넘어가지 않는다")
    void lockFailurePropagates() {
        when(accounts.lockForDeactivation(1L, 9L)).thenThrow(new BusinessException(ErrorCode.NOT_FOUND));

        assertThatThrownBy(() -> service.deactivate(1L, 9L))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.NOT_FOUND));
        verify(reservations, never()).findEarliestActiveByAssignee(anyLong(), anyLong());
    }
}
