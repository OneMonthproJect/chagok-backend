package com.wanted.chagok.domain.part.entity;

/**
 * 부품 단위 (chagok-docs#335 계약 1·4장). {@code EA}(개)는 정수만, {@code L}(리터)는 소수 둘째 자리까지. 만든 뒤 바꿀 수 없다.
 * 단위가 다른 품목의 수량은 합산하지 않는다.
 */
public enum PartUnit {
    EA, L;

    /** 문자열 → 단위. 목록 밖이거나 null이면 null */
    public static PartUnit parse(String value) {
        if (value == null) {
            return null;
        }
        for (PartUnit u : values()) {
            if (u.name().equals(value)) {
                return u;
            }
        }
        return null;
    }

    /** 이 단위가 정수만 받는가 */
    public boolean integerOnly() {
        return this == EA;
    }
}
