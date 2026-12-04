package com.wanted.chagok.domain.part.entity;

/**
 * 재고 이동 유형 (chagok-docs#335 계약 2장 Movement 표). 표의 {@code ck_stock_movement_type}과 같은 값.
 * 부호(늘림·줄임·센 수량으로 맞춤)와 81에서 사장이 직접 남길 수 있는지는 이 enum 한 곳에서 정한다.
 */
public enum MovementType {
    /** 최초 재고(77) */
    INITIAL(Sign.IN, false),
    /** 구매 입고 */
    PURCHASE_IN(Sign.IN, true),
    /** 반품 입고(쓰지 않은 부품을 되돌림) */
    RETURN_IN(Sign.IN, true),
    /** 폐기 */
    DISPOSE(Sign.OUT, true),
    /** 공급업체 반품 */
    SUPPLIER_RETURN(Sign.OUT, true),
    /** 실사 조정 — quantity = 센 수량, 차이는 서버가 계산 */
    STOCKTAKE(Sign.COUNT, true),
    /** 정비 사용(12·84, 2차) */
    MAINTENANCE_OUT(Sign.OUT, false),
    /** 정비 사용 보정(84, 2차) */
    MAINTENANCE_CORRECTION(Sign.COUNT, false);

    /** 수량 칸의 뜻: 늘림·줄임·센 수량으로 맞춤 */
    public enum Sign { IN, OUT, COUNT }

    private final Sign sign;
    private final boolean manual;

    MovementType(Sign sign, boolean manual) {
        this.sign = sign;
        this.manual = manual;
    }

    public Sign sign() {
        return sign;
    }

    /** 81에서 사장이 직접 남길 수 있는 유형인가 */
    public boolean manual() {
        return manual;
    }

    /** 마지막 입고 시각({@code lastInAt})을 바꾸는 유형 — 구매 입고·반품 입고만(chagok-docs#335 빈칸 확정 10) */
    public boolean updatesLastIn() {
        return this == PURCHASE_IN || this == RETURN_IN;
    }

    /** 81에서 쓸 수 있는 유형으로 바꾼다. 목록 밖·81에서 못 쓰는 유형·null이면 null */
    public static MovementType parseManual(String value) {
        if (value == null) {
            return null;
        }
        for (MovementType t : values()) {
            if (t.manual && t.name().equals(value)) {
                return t;
            }
        }
        return null;
    }
}
