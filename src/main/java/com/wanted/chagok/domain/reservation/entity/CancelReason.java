package com.wanted.chagok.domain.reservation.entity;

/**
 * 취소 사유 (P2-E2 3단계, PM 승인 chagok-docs#315 ⑧). 취소(API 20) 때 고르는 선택값이고 고르지 않으면 없다(「미입력」).
 * 값은 V8 CHECK(ck_reservation_cancel_reason)와 같다. 원인 판정이 아니라 직원이 들은 대로 고른 분류다.
 */
public enum CancelReason {
    /** 고객 일정 변경 */
    CUSTOMER_SCHEDULE,
    /** 다른 곳에서 정비 */
    DONE_ELSEWHERE,
    /** 정비가 필요 없어짐 */
    NOT_NEEDED,
    /** 정비소 사정 */
    SHOP_SCHEDULE,
    /** 기타 */
    OTHER;

    /** 문자열 → 값. 모르는 값이면 null(호출하는 쪽이 400으로 바꾼다) */
    public static CancelReason parse(String value) {
        for (CancelReason r : values()) {
            if (r.name().equals(value)) {
                return r;
            }
        }
        return null;
    }
}
