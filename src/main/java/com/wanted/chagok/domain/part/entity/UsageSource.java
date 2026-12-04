package com.wanted.chagok.domain.part.entity;

/**
 * 정비에 쓴 부품의 출처 (chagok-docs#335 계약 2장 UsageInput, 표의 {@code ck_maintenance_part_usage_source}와 같은 값).
 * {@code STOCK}(정비소 재고)만 현재고를 바꾼다 — 외부 구매·고객 지참은 기록만 남긴다.
 */
// LIMIT: 1차에서는 부르는 곳이 없다 — 2차(12 parts·83·84)가 쓴다
public enum UsageSource {
    STOCK, EXTERNAL, CUSTOMER;

    /** 현재고를 바꾸는 출처인가 */
    public boolean changesStock() {
        return this == STOCK;
    }

    /** 문자열 → 출처. 목록 밖이거나 null이면 null */
    public static UsageSource parse(String value) {
        if (value == null) {
            return null;
        }
        for (UsageSource s : values()) {
            if (s.name().equals(value)) {
                return s;
            }
        }
        return null;
    }
}
