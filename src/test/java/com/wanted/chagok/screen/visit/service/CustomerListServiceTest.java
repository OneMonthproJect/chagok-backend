package com.wanted.chagok.screen.visit.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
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
import com.wanted.chagok.global.web.SortSpec;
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
        when(customerReader.search(SHOP, null, limit, false, true)).thenReturn(new CustomerPage(List.of(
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

        CustomerListResponse r = service.search(SHOP, null, limit, false, sort(null));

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
        when(customerReader.search(SHOP, null, limit, true, true)).thenReturn(new CustomerPage(List.of(
            new CustomerPage.Item(2, "이영희", "010-****-0002", false, List.of(),
                com.wanted.chagok.domain.customer.api.CustomerStatus.INACTIVE)), 0, 20, 1, 1));

        CustomerListResponse r = service.search(SHOP, null, limit, true, sort(null));

        assertThat(r.items()).extracting(CustomerListResponse.Item::status)
            .containsExactly(com.wanted.chagok.domain.customer.api.CustomerStatus.INACTIVE);
        verify(customerReader).search(SHOP, null, limit, true, true);
    }

    @Test
    @DisplayName("결과가 없는 쪽(차량 없음)은 maintenance를 부르지 않는다")
    void emptyPageSkipsMaintenance() {
        PageLimit limit = PageLimit.of(0, 20);
        when(customerReader.search(SHOP, "없음", limit, false, true)).thenReturn(new CustomerPage(List.of(), 0, 20, 0, 0));

        assertThat(service.search(SHOP, "없음", limit, false, sort(null)).items()).isEmpty();
        verify(maintenanceReader, never()).findVisitDates(anyLong(), anyCollection());
    }

    // ---------------------------------------------------------------- P2-E5 정렬 (chagok-docs#335)

    private static CustomerPage.Item customer(long id, String name, long... vehicleIds) {
        List<CustomerPage.VehicleItem> vs = java.util.Arrays.stream(vehicleIds)
            .mapToObj(v -> new CustomerPage.VehicleItem(v, "차" + v)).toList();
        return new CustomerPage.Item(id, name, "010-****-000" + id, true, vs);
    }

    private static SortSpec sort(String raw) {
        return SortSpec.parse(raw, CustomerListService.SORTS, CustomerListService.DEFAULT_SORT);
    }

    /** 고객 1~5(차량 v = 고객 id × 10), 최근 방문 1: 2026-03, 2: 없음, 3: 2026-05, 4: 2026-03(같은 날), 5: 없음 */
    private void fiveCustomers(String q) {
        when(customerReader.searchAll(SHOP, q, false)).thenReturn(List.of(
            customer(5, "마"), customer(4, "라", 40), customer(3, "다", 30, 31), customer(2, "나", 20), customer(1, "가", 10)));
        when(maintenanceReader.findVisitDates(eq(SHOP), anyCollection())).thenReturn(Map.of(
            10L, List.of(LocalDate.of(2026, 3, 2)), 30L, List.of(LocalDate.of(2026, 5, 1)), 31L, List.of(LocalDate.of(2025, 1, 1)),
            40L, List.of(LocalDate.of(2026, 3, 2))));
        when(itemStatusService.countStatuses(eq(SHOP), anyCollection())).thenReturn(Map.of());
    }

    @Test
    @DisplayName("최근 방문순: 전체를 정렬한 뒤 쪽을 자른다(2쪽도 전체 기준), 같은 날은 id 내림차순, 방문 없음은 맨 뒤")
    void sortsAllBeforePaging() {
        fiveCustomers(null);

        CustomerListResponse first = service.search(SHOP, null, PageLimit.of(0, 2), false, sort("lastVisitDate"));
        CustomerListResponse second = service.search(SHOP, null, PageLimit.of(1, 2), false, sort("lastVisitDate"));
        CustomerListResponse third = service.search(SHOP, null, PageLimit.of(2, 2), false, sort("lastVisitDate,asc"));

        assertThat(first.items()).extracting(CustomerListResponse.Item::customerId).containsExactly(3L, 4L);
        assertThat(second.items()).extracting(CustomerListResponse.Item::customerId).containsExactly(1L, 5L);
        // 오름차순이어도 방문 없음(5·2)은 맨 뒤
        assertThat(third.items()).extracting(CustomerListResponse.Item::customerId).containsExactly(2L);
        assertThat(first.totalElements()).isEqualTo(5);
        assertThat(first.totalPages()).isEqualTo(3);
        assertThat(first.totalAll()).isEqualTo(5); // 검색어가 없으면 결과 수와 같다
        verify(customerReader, never()).search(anyLong(), any(), any(), org.mockito.ArgumentMatchers.anyBoolean(),
            org.mockito.ArgumentMatchers.anyBoolean());
    }

    @Test
    @DisplayName("이름·방문 수·차량 수 정렬")
    void otherKeys() {
        fiveCustomers(null);
        PageLimit all = PageLimit.of(0, 20);

        assertThat(service.search(SHOP, null, all, false, sort("name")).items())
            .extracting(CustomerListResponse.Item::name).containsExactly("가", "나", "다", "라", "마");
        // 방문 수: 3(2회) → 4·1(1회, id 내림차순) → 5·2(0회)
        assertThat(service.search(SHOP, null, all, false, sort("visitCount")).items())
            .extracting(CustomerListResponse.Item::customerId).containsExactly(3L, 4L, 1L, 5L, 2L);
        assertThat(service.search(SHOP, null, all, false, sort("vehicleCount,asc")).items())
            .extracting(CustomerListResponse.Item::customerId).containsExactly(5L, 4L, 2L, 1L, 3L);
    }

    @Test
    @DisplayName("점검 예정일순: 차량들 중 가장 이른 다음 정비일, 없으면 맨 뒤. 이 정렬만 전체 차량의 항목 상태를 한 번 센다")
    void nextDueDate() {
        fiveCustomers(null);
        when(itemStatusService.countStatuses(eq(SHOP), anyCollection())).thenReturn(Map.of(
            10L, new StatusCount(0, 0, LocalDate.of(2027, 1, 1)),
            30L, new StatusCount(1, 0, LocalDate.of(2026, 11, 1)), 31L, new StatusCount(0, 0, LocalDate.of(2027, 6, 1)),
            40L, new StatusCount(0, 1, LocalDate.of(2026, 12, 20)), 20L, new StatusCount(0, 0)));

        CustomerListResponse r = service.search(SHOP, null, PageLimit.of(0, 20), false, sort("nextDueDate"));

        assertThat(r.items()).extracting(CustomerListResponse.Item::customerId).containsExactly(3L, 4L, 1L, 5L, 2L);
        assertThat(r.items()).extracting(CustomerListResponse.Item::hasUpcomingCheck).containsExactly(true, true, false, false, false);
        verify(itemStatusService, times(1)).countStatuses(eq(SHOP), anyCollection());
    }

    @Test
    @DisplayName("마지막 쪽보다 큰 쪽은 마지막 쪽, 검색어가 있으면 totalAll은 검색 없는 전체 수")
    void clampAndTotalAll() {
        when(customerReader.searchAll(SHOP, "가", false)).thenReturn(List.of(customer(1, "가")));
        when(customerReader.countCustomers(SHOP, false)).thenReturn(5L);

        CustomerListResponse r = service.search(SHOP, "가", PageLimit.of(7, 20), false, sort("name"));

        assertThat(r.page()).isZero();
        assertThat(r.items()).hasSize(1);
        assertThat(r.totalElements()).isEqualTo(1);
        assertThat(r.totalAll()).isEqualTo(5);
    }

    @Test
    @DisplayName("등록순(createdAt)은 기존처럼 DB 쪽 나누기에 방향만 넘긴다")
    void createdAtUsesDbPaging() {
        PageLimit limit = PageLimit.of(0, 20);
        when(customerReader.search(SHOP, null, limit, false, false)).thenReturn(new CustomerPage(List.of(), 0, 20, 0, 0));

        CustomerListResponse r = service.search(SHOP, null, limit, false, sort("createdAt,asc"));

        assertThat(r.items()).isEmpty();
        verify(customerReader, never()).searchAll(anyLong(), any(), org.mockito.ArgumentMatchers.anyBoolean());
    }
}
