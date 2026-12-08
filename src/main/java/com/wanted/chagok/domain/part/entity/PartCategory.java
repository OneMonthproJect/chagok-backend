package com.wanted.chagok.domain.part.entity;

/**
 * 부품 분류 — 정해진 목록에서 고른다(chagok-docs#335 계약 확정값 3, 자유 입력 아님). 표의 {@code ck_part_category}와 같은 값.
 * 요청은 문자열로 받아 서비스가 검사한다(목록 밖이면 400 「분류를 골라 주세요.」, enum 역직렬화 실패로 {@code fieldErrors}가 비지 않게).
 */
public enum PartCategory {
    OIL, FILTER, BRAKE, ELECTRIC, IGNITION, TIRE, CONSUMABLE, ETC;

    /** 문자열 → 분류. 목록 밖이거나 null이면 null */
    public static PartCategory parse(String value) {
        if (value == null) {
            return null;
        }
        for (PartCategory c : values()) {
            if (c.name().equals(value)) {
                return c;
            }
        }
        return null;
    }
}
