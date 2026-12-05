package com.wanted.chagok.global.validation;

import com.wanted.chagok.global.error.BusinessException;
import java.time.LocalDate;

/**
 * 기간 조회 쿼리 날짜({@code from}·{@code to})가 DB DATETIME으로 바꿀 수 있는 범위인지 확인한다 (08 0.3 잘못된 입력 → 400 {@code INVALID_INPUT}).
 * 기간 조회는 {@code [from 00:00, to + 1일 00:00)}로 쿼리하므로 {@code to}가 9999-12-31이면 끝이 {@code 10000-01-01}이 되어
 * MySQL이 거부하고 500이 났다(2차 통합 안정화 D5). 그래서 허용 범위는 1000-01-01 ~ <b>9999-12-30</b>이다.
 * 30({@code CustomerStatsService})·15·42({@code ReservationService#validatePeriod})·58({@code ReportService})이 같은 규칙을 쓴다.
 * 날짜를 DATE 칼럼끼리 비교만 하는 조회(11 방문 이력)는 쓰지 않아도 된다.
 */
public final class QueryDateRange {

    /** DATETIME 하한(MySQL 문서상 지원 범위 시작) */
    public static final LocalDate MIN = LocalDate.of(1000, 1, 1);
    /** {@code to + 1일}이 9999-12-31 이하가 되는 마지막 날 */
    public static final LocalDate MAX = LocalDate.of(9999, 12, 30);

    private QueryDateRange() {
    }

    /**
     * 범위 밖이면 그 필드의 400 {@code INVALID_INPUT}. {@code null}(생략)은 보지 않는다.
     *
     * @param field {@code fieldErrors[].field}로 나갈 쿼리 이름({@code from}·{@code to})
     */
    public static void require(String field, LocalDate date) {
        if (date != null && (date.isBefore(MIN) || date.isAfter(MAX))) {
            throw BusinessException.invalidField(field, "날짜를 확인해 주세요.");
        }
    }
}
