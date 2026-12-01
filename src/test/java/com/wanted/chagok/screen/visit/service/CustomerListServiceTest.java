package com.wanted.chagok.screen.visit.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.wanted.chagok.domain.customer.api.CustomerPage;
import com.wanted.chagok.domain.customer.api.CustomerReader;
import com.wanted.chagok.domain.maintenance.api.MaintenanceReader;
import com.wanted.chagok.global.web.PageLimit;
import com.wanted.chagok.screen.visit.dto.CustomerListResponse;
import com.wanted.chagok.screen.visit.service.ItemStatusService.StatusCount;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * API 05 조립 (D-80 조건 ③ 묶음 조회). 쪽 하나의 고객 여러 명·차량 여러 대를 모아 {@code findVisitDates}·{@code countStatuses}를 각
 * 1회만 부르는지(고객마다 부르지 않음), 고객별로 지표가 제 차량 값으로 묶이는지 본다. 계산 규칙은 {@link CustomerMetricsTest}.
 */
class CustomerListServiceTest {

    private static final long SHOP = 1L;

    private final CustomerReader customerReader = mock(CustomerReader.class);
    private final MaintenanceReader maintenanceReader = mock(MaintenanceReader.class);
    private final ItemStatusService itemStatusService = mock(ItemStatusService.class);
    private final CustomerListService service = new CustomerListService(customerReader, maintenanceReader, itemStatusService);

    @Test
    @DisplayName("고객 3명·차량 4대 쪽: 방문일·도래 수를 각 1회 묶음 조회, 고객마다 제 차량 값으로 지표를 만든다")
    void batchesOncePerPage() {
        PageLimit limit = PageLimit.of(0, 20);
        when(customerReader.search(SHOP, null, limit, false)).thenReturn(new CustomerPage(List.of(
            new CustomerPage.Item(1, "김민수", "010-****-0001", true,
                List.of(new CustomerPage.VehicleItem(11, "12가0001"), new CustomerPage.VehicleItem(12, "34나0002"))),
            new CustomerPage.Item(2, "이영희", "010-****-0002", false, List.of(new CustomerPage.VehicleItem(21, "56다0003"))),
            new CustomerPage.Item(3, "정우성", "010-****-0003", true, List.of(new CustomerPage.VehicleItem(31, "78라0004")))),
            0, 20, 3, 1));
        when(maintenanceReader.findVisitDates(eq(SHOP), anyCollection())).thenReturn(Map.of(
            11L, List.of(LocalDate.of(2026, 3, 2)), 12L, List.of(LocalDate.of(2026, 5, 20), LocalDate.of(2025, 9, 1)),
            21L, List.of(), 31L, List.of(LocalDate.of(2026, 1, 10))));
        when(itemStatusService.countStatuses(eq(SHOP), anyCollection())).thenReturn(Map.of(
            11L, new StatusCount(0, 0), 12L, new StatusCount(1, 0), 21L, new StatusCount(0, 0), 31L, new StatusCount(0, 0)));

        CustomerListResponse r = service.search(SHOP, null, limit, false);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<java.util.Collection<Long>> ids = ArgumentCaptor.forClass(java.util.Collection.class);
        verify(maintenanceReader, times(1)).findVisitDates(eq(SHOP), ids.capture());
        assertThat(ids.getValue()).containsExactlyInAnyOrder(11L, 12L, 21L, 31L);
        verify(itemStatusService, times(1)).countStatuses(eq(SHOP), anyCollection());

        assertThat(r.items()).extracting(CustomerListResponse.Item::lastVisitDate)
            .containsExactly(LocalDate.of(2026, 5, 20), null, LocalDate.of(2026, 1, 10));
        assertThat(r.items()).extracting(CustomerListResponse.Item::visitCount).containsExactly(3, 0, 1);
        assertThat(r.items()).extracting(CustomerListResponse.Item::hasUpcomingCheck).containsExactly(true, false, false);
        assertThat(r.items().get(0).phone()).isEqualTo("010-****-0001"); // 마스킹된 값을 그대로 (08 0.5)
        assertThat(r.totalElements()).isEqualTo(3);
    }

    @Test
    @DisplayName("includeInactive를 customer에 그대로 넘기고, 고객 status를 응답 항목에 싣는다")
    void passesIncludeInactiveAndStatus() {
        PageLimit limit = PageLimit.of(0, 20);
        when(customerReader.search(SHOP, null, limit, true)).thenReturn(new CustomerPage(List.of(
            new CustomerPage.Item(2, "이영희", "010-****-0002", false, List.of(),
                com.wanted.chagok.domain.customer.api.CustomerStatus.INACTIVE)), 0, 20, 1, 1));

        CustomerListResponse r = service.search(SHOP, null, limit, true);

        assertThat(r.items()).extracting(CustomerListResponse.Item::status)
            .containsExactly(com.wanted.chagok.domain.customer.api.CustomerStatus.INACTIVE);
        verify(customerReader).search(SHOP, null, limit, true);
    }

    @Test
    @DisplayName("결과가 없는 쪽(차량 없음)은 maintenance를 부르지 않는다")
    void emptyPageSkipsMaintenance() {
        PageLimit limit = PageLimit.of(0, 20);
        when(customerReader.search(SHOP, "없음", limit, false)).thenReturn(new CustomerPage(List.of(), 0, 20, 0, 0));

        assertThat(service.search(SHOP, "없음", limit, false).items()).isEmpty();
        verify(maintenanceReader, never()).findVisitDates(anyLong(), anyCollection());
    }
}
