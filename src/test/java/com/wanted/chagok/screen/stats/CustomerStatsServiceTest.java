package com.wanted.chagok.screen.stats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.wanted.chagok.domain.customer.api.CustomerReader;
import com.wanted.chagok.domain.maintenance.api.MaintenanceReader;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.screen.stats.dto.CustomerStatsResponse;
import com.wanted.chagok.screen.stats.service.CustomerStatsService;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * API 30 집계 규칙 (04 F-STAT-01, 08 8.2). 방문 판정(외부만 있는 방문 제외·방문일)은 {@code maintenance.api}의 몫이라 목으로 두고,
 * 여기서는 차량 방문일을 고객으로 묶어 「기간 안 + from 이전」을 세는 규칙과 기간 경계만 본다. 기간은 2026-11-01 ~ 2026-11-30.
 */
class CustomerStatsServiceTest {

    private static final long SHOP = 1L;
    private static final LocalDate FROM = LocalDate.of(2026, 11, 1);
    private static final LocalDate TO = LocalDate.of(2026, 11, 30);

    private final CustomerReader customerReader = mock(CustomerReader.class);
    private final MaintenanceReader maintenanceReader = mock(MaintenanceReader.class);
    private final CustomerStatsService service = new CustomerStatsService(customerReader, maintenanceReader);

    @Test
    @DisplayName("재방문 = 기간 안 방문 + from 이전 방문. 처음 온 고객이 기간 안에 두 번 와도, 기간 전에만 온 고객도 재방문이 아니다")
    void returningDefinition() {
        // 고객 10: 10월 + 11월 → 재방문 / 고객 20: 11월에만 두 번 → 아님 / 고객 30: 10월에만 → 아님
        // 고객 40: 차량 두 대 — 41은 9월, 42는 11월 → 고객 단위로 묶어 재방문
        when(customerReader.findVehicleCustomerIds(SHOP)).thenReturn(Map.of(11L, 10L, 21L, 20L, 31L, 30L, 41L, 40L, 42L, 40L));
        when(maintenanceReader.findVisitDates(anyLong(), any())).thenReturn(Map.of(
            11L, List.of(LocalDate.of(2026, 11, 20), LocalDate.of(2026, 10, 5)),
            21L, List.of(LocalDate.of(2026, 11, 25), LocalDate.of(2026, 11, 3)),
            31L, List.of(LocalDate.of(2026, 10, 1)),
            41L, List.of(LocalDate.of(2026, 9, 9)),
            42L, List.of(LocalDate.of(2026, 11, 15))));
        when(customerReader.countRegistered(SHOP, FROM, TO)).thenReturn(3L);

        assertThat(service.stats(SHOP, FROM, TO)).isEqualTo(new CustomerStatsResponse(3, 2));
    }

    @Test
    @DisplayName("경계: from 당일·to 당일 방문은 기간 안, from 전날 방문은 「이전」, to 다음 날 방문은 세지 않는다")
    void periodBoundaries() {
        when(customerReader.findVehicleCustomerIds(SHOP)).thenReturn(Map.of(1L, 100L, 2L, 200L, 3L, 300L));
        when(maintenanceReader.findVisitDates(anyLong(), any())).thenReturn(Map.of(
            1L, List.of(FROM, FROM.minusDays(1)),          // 기간 첫날 + 전날 → 재방문
            2L, List.of(TO, LocalDate.of(2026, 1, 1)),       // 기간 끝날 + 올해 초 → 재방문
            3L, List.of(TO.plusDays(1), FROM.minusDays(1)))); // 기간 다음 날은 세지 않음 → 아님

        assertThat(service.stats(SHOP, FROM, TO).returningCustomers()).isEqualTo(2);
    }

    @Test
    @DisplayName("방문·차량이 없으면 0이고 maintenance를 부르지 않는다. from = to(하루)도 된다")
    void empty() {
        when(customerReader.findVehicleCustomerIds(SHOP)).thenReturn(Map.of());

        assertThat(service.stats(SHOP, FROM, FROM)).isEqualTo(new CustomerStatsResponse(0, 0));
        verify(maintenanceReader, never()).findVisitDates(anyLong(), any());
    }

    @Test
    @DisplayName("from > to → 400 INVALID_INPUT(from), 조회하지 않는다 (08 8.2, 15·42와 같은 규칙)")
    void fromAfterTo() {
        assertThatThrownBy(() -> service.stats(SHOP, TO, FROM))
            .isInstanceOfSatisfying(BusinessException.class, e -> {
                assertThat(e.code()).isEqualTo(ErrorCode.INVALID_INPUT);
                assertThat(e.fieldErrors()).extracting("field").containsExactly("from");
            });
        verify(customerReader, never()).countRegistered(anyLong(), any(), any());
    }
}
