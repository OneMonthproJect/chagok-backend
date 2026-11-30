package com.wanted.chagok.domain.contact.entity;

/**
 * 연락 결과 6개 값 (04 F-CON-02, 08 29번, D-59). V3의 {@code ck_contact_log_result} CHECK가 허용하는 값과 같다.
 */
public enum ContactResult {
    /** 예약함 — 화면이 예약 등록으로 이동한다. */
    RESERVED,
    /** 부재. */
    ABSENT,
    /** 이미 정비함 — 화면이 외부 정비 기록으로 이동한다. */
    ALREADY_DONE,
    /** 연락함. */
    CONTACTED,
    /** 번호 오류 — 꼬리표만 남긴다. */
    WRONG_NUMBER,
    /** 연락 거부 — 화면이 동의 해제 확인 대화상자를 띄운다. 자동 해제는 없다. */
    REFUSED
}
