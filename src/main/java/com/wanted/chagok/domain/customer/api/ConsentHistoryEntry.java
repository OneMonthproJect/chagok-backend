package com.wanted.chagok.domain.customer.api;

import java.time.LocalDateTime;

/** 동의 이력 한 줄 (P2-B5, API 66). 바뀐 뒤의 동의 값·시각·계기·바꾼 직원 id. 직원 이름은 screen이 account에서 붙인다. */
public record ConsentHistoryEntry(boolean consent, LocalDateTime changedAt, ConsentSource source, long changedByStaffId) {
}
