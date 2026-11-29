package com.wanted.chagok.screen.visit.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.wanted.chagok.screen.visit.service.ItemStatusService.StatusCount;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 고객 지표 묶기 (04 F-CUS-09, 08 05·07). 방문 판정·상태 판정은 각자의 테스트가 맡고 여기서는 고객 단위로 모으는 규칙만 본다. */
class CustomerMetricsTest {

    @Test
    @DisplayName("여러 차량 고객: 최근 방문일은 차량들 중 가장 늦은 날, 방문 수는 차량별 합, 한 차량이라도 도래·임박이면 점검 예정")
    void multipleVehicles() {
        CustomerMetrics m = CustomerMetrics.of(List.of(1L, 2L),
            Map.of(1L, List.of(LocalDate.of(2026, 3, 2), LocalDate.of(2025, 9, 1)), 2L, List.of(LocalDate.of(2026, 5, 20))),
            Map.of(1L, new StatusCount(0, 0), 2L, new StatusCount(0, 1)));

        assertThat(m).isEqualTo(new CustomerMetrics(LocalDate.of(2026, 5, 20), 3, true));
    }

    @Test
    @DisplayName("방문 0회·모두 여유: null·0·false / 차량 없음도 같다")
    void noVisitsNoUpcoming() {
        assertThat(CustomerMetrics.of(List.of(1L), Map.of(1L, List.of()), Map.of(1L, new StatusCount(0, 0))))
            .isEqualTo(new CustomerMetrics(null, 0, false));
        assertThat(CustomerMetrics.of(List.of(), Map.of(), Map.of()))
            .isEqualTo(new CustomerMetrics(null, 0, false));
    }

    @Test
    @DisplayName("도래만 있어도 점검 예정 (dueCount + soonCount > 0, 07과 같은 기준)")
    void dueOnlyIsUpcoming() {
        assertThat(CustomerMetrics.of(List.of(1L), Map.of(), Map.of(1L, new StatusCount(2, 0))).hasUpcomingCheck()).isTrue();
    }
}
