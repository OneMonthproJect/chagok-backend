package com.wanted.chagok.global.auth;

/**
 * 토큰을 받은 뒤 바뀔 수 있는 계정 상태 (08 0.6, 11 3.3.1, D-60~D-62, D-79). {@code account} 도메인이 판정해 {@link AccountStatusReader}로
 * 알려 주고, {@code global/auth}의 요청 확인({@link AccountStatusFilter})이 각 상태를 08 0.6의 응답 코드로 바꾼다.
 * {@code global}은 {@code domain}을 import하지 못하므로(CONVENTIONS 3·5장) 이 값이 두 쪽 사이의 계약이다.
 *
 * <p>순서는 08 0.6 표의 순서다: 1 행 없음 → 1b 정비소 정지 → 2 비활성 → 3 임시 비밀번호 → 4 약관 동의 전 → 5 사업장 필수정보 미완료(P2-E1). 앞의 것이 먼저 판정된다
 * (정지 정비소의 비활성 정비사도 {@code SHOP_SUSPENDED}, 01 로그인 순서와 같다 — chagok-docs#323 계약 확정본 ⓐ).
 */
public enum AccountStatus {
    /** 모두 통과. 역할·경로 규칙대로 처리한다. */
    OK,
    /** 토큰의 {@code staffId}에 해당하는 {@code staff} 행이 없음 (서명·만료가 유효해도) → 401 {@code AUTH_REQUIRED}. */
    NOT_FOUND,
    /**
     * {@code staff} 행의 {@code shop_id}로 읽은 정비소가 정지(33) 상태 (사장·정비사 모두) → 403 {@code SHOP_SUSPENDED}. 허용 API 없음(03 포함).
     * 재개(34)하면 같은 토큰으로 다시 쓴다. 정비소 행이 없으면 이 값이 아니라 {@link #NOT_FOUND}다.
     */
    SHOP_SUSPENDED,
    /** {@code staff.active = false} (정비사, P1 34-3) → 403 {@code ACCOUNT_INACTIVE}. 허용 API 없음. */
    INACTIVE,
    /** {@code password_change_required = true} (사장·정비사) → 403 {@code PASSWORD_CHANGE_REQUIRED}. 허용: 03·24. */
    PASSWORD_CHANGE_REQUIRED,
    /** 사장이고 그 정비소에 현재 약관 버전 동의 기록이 없음 → 403 {@code TERMS_AGREEMENT_REQUIRED}. 허용: 03·24·52. */
    TERMS_AGREEMENT_REQUIRED,
    /**
     * 사장이고 그 정비소의 사업장 필수정보(6칸 + 7개 요일)가 미완료 (P2-E1, 08 0.6 새 5번) → 403 {@code SHOP_PROFILE_REQUIRED}.
     * 허용: 03·67·68·69·70·73. 정비사는 이 상태가 없다(사장 미완료여도 업무 계속). 완료하면 같은 토큰으로 다음 요청부터 통한다.
     */
    SHOP_PROFILE_REQUIRED
}
