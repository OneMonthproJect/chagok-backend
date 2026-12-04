package com.wanted.chagok.domain.part.entity;

import java.math.BigDecimal;

/**
 * 재고 수량 규칙 한 곳 (chagok-docs#335 계약 4장): 0 ~ 99,999.99, {@code EA}는 정수, {@code L}은 소수 둘째 자리까지.
 * 형식 검사(문구)와 응답용 표기 정리를 함께 둔다. 서비스(요청 검사)와 {@link Part}(입출고 상한)가 같은 값을 쓴다.
 */
public final class Quantity {

    public static final BigDecimal MAX = new BigDecimal("99999.99");

    public static final String REQUIRED = "필수 입력입니다.";
    public static final String EA_FORMAT = "0 이상의 정수로 입력해 주세요.";
    public static final String L_FORMAT = "0 이상, 소수 둘째 자리까지 입력해 주세요.";
    public static final String TOO_MANY = "99,999.99 이하로 입력해 주세요.";
    public static final String POSITIVE = "0보다 큰 수량을 입력해 주세요.";

    private Quantity() {
    }

    /**
     * 수량 하나의 형식 오류 문구. 없으면 null.
     *
     * @param unit     단위. 부품을 아직 모를 때(없는·다른 정비소 partId)는 {@code L}을 넘겨 단위와 무관한 검사만 한다(08 0.1 형식 → 소유)
     * @param positive true면 0도 오류(81의 실사 조정 밖 유형)
     */
    public static String error(BigDecimal value, PartUnit unit, boolean positive) {
        if (value == null) {
            return REQUIRED;
        }
        String format = unit.integerOnly() ? EA_FORMAT : L_FORMAT;
        if (value.signum() < 0) {
            return format;
        }
        int scale = value.stripTrailingZeros().scale();
        if (scale > (unit.integerOnly() ? 0 : 2)) {
            return format;
        }
        if (value.compareTo(MAX) > 0) {
            return TOO_MANY;
        }
        if (positive && value.signum() == 0) {
            return POSITIVE;
        }
        return null;
    }

    /** 응답 표기: DECIMAL(10,2)의 {@code 12.00}을 {@code 12}로, {@code 3.50}을 {@code 3.5}로 (계약 확정값 7 — JSON 숫자) */
    public static BigDecimal plain(BigDecimal value) {
        if (value == null) {
            return null;
        }
        BigDecimal stripped = value.stripTrailingZeros();
        return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
    }
}
