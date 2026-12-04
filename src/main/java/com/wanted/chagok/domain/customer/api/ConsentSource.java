package com.wanted.chagok.domain.customer.api;

/** 동의 값이 바뀐 계기 (P2-B5, 07 {@code customer_consent_history.source}). */
public enum ConsentSource {
    /** API 06 고객 등록 */
    REGISTER,
    /** API 22 고객 수정 (연락 거부 → 동의 해제 확인 후 호출도 여기) */
    UPDATE,
    /** API 49 익명화 (동의가 켜져 있었을 때만) */
    ANONYMIZE
}
