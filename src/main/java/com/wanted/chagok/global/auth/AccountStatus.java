package com.wanted.chagok.global.auth;

/**
 * 토큰을 받은 뒤 바뀔 수 있는 계정 상태 (08 0.6, 11 3.3.1, D-60~D-62, D-79). {@code account} 도메인이 판정해 {@link AccountStatusReader}로
 * 알려 주고, {@code global/auth}의 요청 확인({@link AccountStatusFilter})이 각 상태를 08 0.6의 응답 코드로 바꾼다.
 * {@code global}은 {@code domain}을 import하지 못하므로(CONVENTIONS 3·5장) 이 값이 두 쪽 사이의 계약이다.
 *
 * <p>순서는 08 0.6 표의 순서다: 1 행 없음 → 2 비활성 → 3 임시 비밀번호 → 4 약관 동의 전. 앞의 것이 먼저 판정된다.
 */
public enum AccountStatus {
    /** 모두 통과. 역할·경로 규칙대로 처리한다. */
    OK,
    /** 토큰의 {@code staffId}에 해당하는 {@code staff} 행이 없음 (서명·만료가 유효해도) → 401 {@code AUTH_REQUIRED}. */
    NOT_FOUND,
    /** {@code staff.active = false} (정비사, P1 34-3) → 403 {@code ACCOUNT_INACTIVE}. 허용 API 없음. */
    INACTIVE,
    /** {@code password_change_required = true} (사장·정비사) → 403 {@code PASSWORD_CHANGE_REQUIRED}. 허용: 03·24. */
    PASSWORD_CHANGE_REQUIRED,
    /** 사장이고 그 정비소에 현재 약관 버전 동의 기록이 없음 → 403 {@code TERMS_AGREEMENT_REQUIRED}. 허용: 03·24·52. */
    TERMS_AGREEMENT_REQUIRED
}
