package com.wanted.chagok.domain.account.api;

/**
 * account가 {@code screen/lifecycle}에 주는 쓰기 계약: 정비사 비활성화 (API 50, F-STF-01, D-57·D-62, D-74). 유효 예약 확인(K10)은
 * account가 아니라 호출하는 쪽({@code screen/lifecycle})이 {@code reservation.api}로 하고, 이 계약은 그 판정 앞뒤의 두 단계만 맡는다.
 * 같은 트랜잭션 안에서 {@link #lockForDeactivation} → (예약 확인) → {@link #deactivate} 순서로 부른다. 구현은 {@code StaffService}.
 */
public interface StaffAccountManager {

    /**
     * 비활성화할 정비사를 찾아 행을 잠근다(호출한 쪽 트랜잭션이 끝날 때까지). 잠금은 예약 등록·변경의 담당 확인
     * ({@code StaffReader#requireActiveAssignee})과 같은 행이라, 판정과 쓰기 사이에 그 정비사를 담당으로 한 예약이 새로 생기지 않는다(D-88).
     * 없거나 다른 정비소 계정이면 404 {@code NOT_FOUND}(둘을 구분하지 않는다, X15), 대상이 사장이면 400 {@code INVALID_INPUT}
     * (필드 {@code staffId}). 정비소는 토큰의 값만 쓴다(07 I-3).
     */
    StaffTarget lockForDeactivation(long shopId, long staffId);

    /** 잠근 정비사를 비활성화한다. 이미 비활성이면 아무것도 바꾸지 않는다. */
    void deactivate(long shopId, long staffId);

    /** 비활성화 대상의 현재 상태. */
    record StaffTarget(long staffId, boolean active) {
    }
}
