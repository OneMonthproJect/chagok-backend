package com.wanted.chagok.domain.customer.api;

/**
 * 고객 상태 (07 3.4 {@code customer.status}, F-CUS-10). {@code ANONYMIZED}는 익명화(F-CUS-11)로만 되고 되돌릴 수 없다.
 * 비활성·익명화 고객은 새 예약·정비 기록 등을 받지 않는다.
 */
public enum CustomerStatus {
    ACTIVE,
    INACTIVE,
    ANONYMIZED
}
