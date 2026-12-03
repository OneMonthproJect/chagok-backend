package com.wanted.chagok.global.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import java.time.LocalDate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class QueryDateRangeTest {

    @Test
    @DisplayName("1000-01-01 ~ 9999-12-30은 통과, 생략(null)도 통과")
    void insideRange() {
        assertThatCode(() -> QueryDateRange.require("from", LocalDate.of(1000, 1, 1))).doesNotThrowAnyException();
        assertThatCode(() -> QueryDateRange.require("to", LocalDate.of(9999, 12, 30))).doesNotThrowAnyException();
        assertThatCode(() -> QueryDateRange.require("to", null)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("9999-12-31(쿼리 끝이 10000-01-01)·0999-12-31은 그 필드의 400 INVALID_INPUT (D5)")
    void outsideRange() {
        assertThatThrownBy(() -> QueryDateRange.require("to", LocalDate.of(9999, 12, 31)))
            .isInstanceOfSatisfying(BusinessException.class, e -> {
                assertThat(e.code()).isEqualTo(ErrorCode.INVALID_INPUT);
                assertThat(e.fieldErrors()).extracting(f -> f.field()).containsExactly("to");
            });
        assertThatThrownBy(() -> QueryDateRange.require("from", LocalDate.of(999, 12, 31)))
            .isInstanceOfSatisfying(BusinessException.class, e ->
                assertThat(e.fieldErrors()).extracting(f -> f.field()).containsExactly("from"));
    }
}
