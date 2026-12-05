package com.wanted.chagok.domain.maintenance.dto;

import java.time.LocalDate;

/**
 * API 11 선택 필터 (chagok-docs#317 03-2). 모두 {@code null}이면 거르지 않는다(지금과 같은 결과).
 *
 * @param itemId 그 항목 기록이 있는 방문만, 방문 안의 기록도 그 항목만. 끈 항목도 받고, 없는 항목이면 빈 결과
 * @param from   방문일({@code visitDate}) 이 날 이후(포함)
 * @param to     방문일 이 날까지(포함)
 */
public record VisitFilter(Long itemId, LocalDate from, LocalDate to) {

    public static final VisitFilter NONE = new VisitFilter(null, null, null);

    public boolean matchesDate(LocalDate visitDate) {
        return (from == null || !visitDate.isBefore(from)) && (to == null || !visitDate.isAfter(to));
    }
}
