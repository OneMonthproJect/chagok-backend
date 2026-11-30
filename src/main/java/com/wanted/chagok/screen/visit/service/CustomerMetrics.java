package com.wanted.chagok.screen.visit.service;

import com.wanted.chagok.screen.visit.service.ItemStatusService.StatusCount;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 고객 지표 (04 F-CUS-09, 08 05·07). 05·07이 같은 값을 내도록 이 한 곳에서 묶는다(D-80 조건 ②). 방문 판정은
 * {@code maintenance.api} {@code findVisitDates}가, 도래·임박 수는 {@link ItemStatusService#countStatuses}가 하고 여기서는 고객의
 * 차량들로 모으기만 한다.
 *
 * @param lastVisitDate    그 고객 차량들의 가장 늦은 방문일, 방문이 없으면 null
 * @param visitCount       그 고객 차량들의 방문 수 (방문 = {@code visit_key} 하나이고 차량마다 따로 저장되므로 차량별 수의 합)
 * @param hasUpcomingCheck 어느 차량이든 {@code dueCount + soonCount > 0} (07과 같은 판정, 동의와 무관)
 */
record CustomerMetrics(LocalDate lastVisitDate, int visitCount, boolean hasUpcomingCheck) {

    static CustomerMetrics of(Collection<Long> vehicleIds, Map<Long, List<LocalDate>> visitDates,
                              Map<Long, StatusCount> counts) {
        LocalDate last = null;
        int visits = 0;
        boolean upcoming = false;
        for (Long vehicleId : vehicleIds) {
            List<LocalDate> dates = visitDates.getOrDefault(vehicleId, List.of());
            visits += dates.size();
            LocalDate latest = dates.stream().filter(Objects::nonNull).max(LocalDate::compareTo).orElse(null);
            if (latest != null && (last == null || latest.isAfter(last))) {
                last = latest;
            }
            StatusCount c = counts.get(vehicleId);
            if (c != null && c.dueCount() + c.soonCount() > 0) {
                upcoming = true;
            }
        }
        return new CustomerMetrics(last, visits, upcoming);
    }
}
