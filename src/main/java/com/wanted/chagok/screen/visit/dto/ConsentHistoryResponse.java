package com.wanted.chagok.screen.visit.dto;

import com.wanted.chagok.domain.customer.api.ConsentSource;
import java.time.LocalDateTime;

/** API 66 항목 (P2-B5): 바뀐 뒤의 동의 값, 시각, 계기, 바꾼 직원(이름은 비활성 직원도 보인다). */
public record ConsentHistoryResponse(boolean consent, LocalDateTime changedAt, ConsentSource source,
                                     long changedByStaffId, String changedByName) {
}
