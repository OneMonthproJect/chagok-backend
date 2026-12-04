package com.wanted.chagok.domain.part.entity;

import java.math.BigDecimal;

/**
 * 재고 상태 — 저장하지 않고 조회 때 계산한다(CONVENTIONS 1장 6번). 판정은 이 한 곳({@link #of})이고, 75 목록의 {@code stock} 거르기
 * 쿼리({@code PartRepository#search})가 같은 경계를 SQL로 옮겨 쓴다. 화면은 계산하지 않고 이 값만 보인다 (chagok-docs#335 계약 2장).
 */
public enum StockStatus {
    /** 현재고 0 */
    OUT,
    /** 0 < 현재고 ≤ 안전재고 (안전재고가 0이면 없음) */
    LOW,
    /** 그 밖 */
    OK;

    public static StockStatus of(BigDecimal current, BigDecimal safety) {
        if (current.signum() == 0) {
            return OUT;
        }
        if (safety.signum() > 0 && current.compareTo(safety) <= 0) {
            return LOW;
        }
        return OK;
    }

    /** 문자열 → 상태. 목록 밖이거나 null이면 null */
    public static StockStatus parse(String value) {
        if (value == null) {
            return null;
        }
        for (StockStatus s : values()) {
            if (s.name().equals(value)) {
                return s;
            }
        }
        return null;
    }
}
