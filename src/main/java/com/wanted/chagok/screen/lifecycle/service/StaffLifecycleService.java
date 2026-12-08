package com.wanted.chagok.screen.lifecycle.service;

import com.wanted.chagok.domain.account.api.StaffAccountManager;
import com.wanted.chagok.domain.account.api.StaffAccountManager.StaffTarget;
import com.wanted.chagok.domain.reservation.api.ReservationReader;
import com.wanted.chagok.global.audit.AuditLog;
import com.wanted.chagok.global.audit.AuditLog.Event;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.screen.lifecycle.dto.StaffDeactivateResponse;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 정비사 비활성화 (API 50, F-STF-01, K10, D-57·D-62, D-74). 두 도메인(account·reservation)에 걸친 판정이라 화면 조립 층이 맡는다:
 * {@code account → reservation} 방향을 만들지 않는다. 한 트랜잭션에서 (1) 대상 정비사 행을 잠그고 → (2) 그 정비사가 담당인 유효 예약이
 * 있는지 {@code reservation.api}로 확인하고 → (3) 비활성화한다. 예약 등록·재배정(16·19)은 같은 행을 잠근 뒤 활성 여부를 다시 보므로
 * 판정과 쓰기 사이에 새 담당 예약이 생기지 않는다(D-88). 사장만 부를 수 있다는 것은 SecurityConfig의 URL 규칙이 본다(CONVENTIONS 4장).
 */
@Service
public class StaffLifecycleService {

    private final StaffAccountManager staffAccountManager;
    private final ReservationReader reservationReader;

    public StaffLifecycleService(StaffAccountManager staffAccountManager, ReservationReader reservationReader) {
        this.staffAccountManager = staffAccountManager;
        this.reservationReader = reservationReader;
    }

    /**
     * 순서(08 8.1 50, chagok-docs#216): 없음·남의 정비소 404 → 사장 계정 400 → 이미 비활성이면 409 {@code INVALID_STATUS_TRANSITION}
     * (멱등 200으로 두지 않는다. 아무것도 바꾸지 않고 예약 확인도 하지 않는다) → 담당 유효 예약이 있으면
     * 409 {@code HAS_ACTIVE_RESERVATION} + 가장 이른 예약 번호 → 비활성화.
     */
    // READ_COMMITTED: 대상 행을 잠근 뒤의 읽기가 지금의 값을 보게 한다(예약 등록 16과 같은 이유, D-88)
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public StaffDeactivateResponse deactivate(long shopId, long staffId) {
        StaffTarget target = staffAccountManager.lockForDeactivation(shopId, staffId);
        if (!target.active()) {
            throw new BusinessException(ErrorCode.INVALID_STATUS_TRANSITION);
        }
        reservationReader.findEarliestActiveByAssignee(shopId, staffId).ifPresent(reservation -> {
            throw new BusinessException(ErrorCode.HAS_ACTIVE_RESERVATION, Map.of("reservationId", reservation.reservationId()));
        });
        staffAccountManager.deactivate(shopId, staffId);
        AuditLog.ok(Event.STAFF_DEACTIVATED, AuditLog.staff(staffId));
        return new StaffDeactivateResponse(staffId, false);
    }
}
