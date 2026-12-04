package com.wanted.chagok.screen.visit.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.wanted.chagok.domain.customer.api.CustomerReader;
import com.wanted.chagok.domain.customer.api.CustomerStatus;
import com.wanted.chagok.domain.customer.api.VehicleListRow;
import com.wanted.chagok.domain.maintenance.api.MaintenanceReader;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.web.PageLimit;
import com.wanted.chagok.global.web.SortSpec;
import com.wanted.chagok.screen.visit.dto.VehicleListResponse;
import com.wanted.chagok.screen.visit.service.ItemStatusService.StatusCount;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.assertj.core.api.Assertions;

/** 차량 목록 (P2-E5 S-05 「차량」 보기, chagok-docs#335 규약 3장): 검색·정렬·쪽 자르기·묶음 조회. DB 없이 돈다. */
class VehicleListServiceTest {

    private static final long SHOP = 1L;

    private final CustomerReader customerReader = mock(CustomerReader.class);
    private final MaintenanceReader maintenanceReader = mock(MaintenanceReader.class);
    private final ItemStatusService itemStatusService = mock(ItemStatusService.class);
    private final VehicleListService service = new VehicleListService(customerReader, maintenanceReader, itemStatusService);

    // customer.api가 주는 순서(차량 id 내림차순)
    private static final List<VehicleListRow> ROWS = List.of(
        new VehicleListRow(40, "40차1010", "Avante", 2021, 52000, true, 4, "노은찬", CustomerStatus.ACTIVE, "010-****-0004"),
        new VehicleListRow(30, "12가-0001", "쏘나타", null, 81000, true, 3, "김민수", CustomerStatus.ACTIVE, "010-****-0003"),
        new VehicleListRow(20, "34나0002", "그랜저", 2018, null, true, 2, "이영희", CustomerStatus.ACTIVE, "010-****-0002"),
        new VehicleListRow(10, "56다0003", "쏘나타", 2018, 120000, true, 1, "정우성", CustomerStatus.ACTIVE, "010-****-0001"));

    private static final Map<Long, List<LocalDate>> VISITS = Map.of(
        40L, List.of(LocalDate.of(2026, 5, 1)),
        30L, List.of(),
        20L, List.of(LocalDate.of(2026, 11, 2), LocalDate.of(2025, 3, 1), LocalDate.of(2024, 1, 5)),
        10L, List.of(LocalDate.of(2026, 5, 1), LocalDate.of(2026, 1, 1)));

    private static final Map<Long, StatusCount> COUNTS = Map.of(
        40L, new StatusCount(0, 0, LocalDate.of(2027, 1, 1)),
        30L, new StatusCount(0, 0, null),
        20L, new StatusCount(1, 0, LocalDate.of(2026, 11, 30)),
        10L, new StatusCount(0, 1, LocalDate.of(2026, 12, 20)));

    @BeforeEach
    void stub() {
        when(customerReader.findVehicleRows(SHOP, false)).thenReturn(ROWS);
        when(maintenanceReader.findVisitDates(eq(SHOP), anyCollection())).thenReturn(VISITS);
        when(itemStatusService.countStatuses(eq(SHOP), anyCollection())).thenReturn(COUNTS);
    }

    private VehicleListResponse list(String q, String sort, int page, int size) {
        return service.list(SHOP, q, PageLimit.of(page, size), false,
            SortSpec.parse(sort, VehicleListService.SORTS, VehicleListService.DEFAULT_SORT));
    }

    private static List<Long> ids(VehicleListResponse r) {
        return r.items().stream().map(VehicleListResponse.Item::vehicleId).toList();
    }

    @Test
    @DisplayName("기본 = 최근 등록순(차량 id 내림차순), 항목에 고객·방문·다음 정비일을 붙이고 묶음 조회는 쪽의 차량만 각 1회")
    void defaultOrderAndItem() {
        VehicleListResponse r = list(null, null, 0, 2);

        assertThat(ids(r)).containsExactly(40L, 30L);
        VehicleListResponse.Item first = r.items().get(0);
        assertThat(first.customerName()).isEqualTo("노은찬");
        assertThat(first.phone()).isEqualTo("010-****-0004"); // 마스킹된 값 그대로(D-40)
        assertThat(first.lastVisitDate()).isEqualTo(LocalDate.of(2026, 5, 1));
        assertThat(first.visitCount()).isEqualTo(1);
        assertThat(first.nextDueDate()).isEqualTo(LocalDate.of(2027, 1, 1));
        assertThat(r.items().get(1).lastVisitDate()).isNull();
        assertThat(r.totalElements()).isEqualTo(4);
        assertThat(r.totalPages()).isEqualTo(2);
        assertThat(r.totalAll()).isEqualTo(4);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Collection<Long>> visitIds = ArgumentCaptor.forClass(Collection.class);
        verify(maintenanceReader, times(1)).findVisitDates(eq(SHOP), visitIds.capture());
        assertThat(visitIds.getValue()).containsExactly(40L, 30L);
        verify(itemStatusService, times(1)).countStatuses(eq(SHOP), anyCollection());
    }

    @Test
    @DisplayName("오래된 등록순·차량번호순")
    void idAndPlateOrder() {
        assertThat(ids(list(null, "createdAt,asc", 0, 10))).containsExactly(10L, 20L, 30L, 40L);
        assertThat(ids(list(null, "plateNumber", 0, 10))).containsExactly(30L, 20L, 40L, 10L);
    }

    @Test
    @DisplayName("최근 방문순: 방문 없음은 맨 뒤, 같은 날은 차량 id 내림차순 — 2쪽도 전체 기준")
    void lastVisitOrderAcrossPages() {
        assertThat(ids(list(null, "lastVisitDate,desc", 0, 2))).containsExactly(20L, 40L);
        assertThat(ids(list(null, "lastVisitDate,desc", 1, 2))).containsExactly(10L, 30L);
        assertThat(ids(list(null, "lastVisitDate,asc", 0, 10))).containsExactly(40L, 10L, 20L, 30L);
    }

    @Test
    @DisplayName("정비 횟수·연식·주행거리·다음 정비일 정렬 (값 없음 맨 뒤)")
    void otherSorts() {
        assertThat(ids(list(null, "visitCount", 0, 10))).containsExactly(20L, 10L, 40L, 30L);
        assertThat(ids(list(null, "modelYear,desc", 0, 10))).containsExactly(40L, 20L, 10L, 30L);
        assertThat(ids(list(null, "latestMileage,asc", 0, 10))).containsExactly(40L, 30L, 10L, 20L);
        assertThat(ids(list(null, "nextDueDate", 0, 10))).containsExactly(20L, 10L, 40L, 30L);
    }

    @Test
    @DisplayName("검색: 차량번호(하이픈·공백 무시)·차종(대소문자 무시)·고객 이름, totalAll은 검색 없는 수")
    void search() {
        assertThat(ids(list("12가 0001", null, 0, 10))).containsExactly(30L);
        assertThat(ids(list("avan", null, 0, 10))).containsExactly(40L);
        assertThat(ids(list("쏘나타", null, 0, 10))).containsExactly(30L, 10L);
        VehicleListResponse byName = list("이영", null, 0, 10);
        assertThat(ids(byName)).containsExactly(20L);
        assertThat(byName.totalElements()).isEqualTo(1);
        assertThat(byName.totalAll()).isEqualTo(4);
        assertThat(list("없는값", null, 0, 10).items()).isEmpty();
    }

    @Test
    @DisplayName("범위 밖 쪽은 마지막 쪽(응답 page가 실제 쪽)")
    void clampsToLastPage() {
        VehicleListResponse r = list(null, null, 9, 3);
        assertThat(r.page()).isEqualTo(1);
        assertThat(ids(r)).containsExactly(10L);
    }

    @Test
    @DisplayName("허용 밖 정렬(lastMaintenanceDate·phone)은 400 field sort")
    void rejectsUnknownSort() {
        for (String bad : List.of("lastMaintenanceDate", "phone", "plateNumber,up")) {
            Assertions.assertThatThrownBy(() -> SortSpec.parse(bad, VehicleListService.SORTS, VehicleListService.DEFAULT_SORT))
                .isInstanceOf(BusinessException.class);
        }
    }

    @Test
    @DisplayName("includeInactive를 customer에 그대로 넘긴다, 차량이 없으면 빈 목록·0쪽")
    void passesIncludeInactiveAndEmpty() {
        when(customerReader.findVehicleRows(SHOP, true)).thenReturn(List.of());
        VehicleListResponse r = service.list(SHOP, null, PageLimit.of(3, 20), true,
            SortSpec.parse(null, VehicleListService.SORTS, VehicleListService.DEFAULT_SORT));
        assertThat(r.items()).isEmpty();
        assertThat(r.page()).isZero();
        assertThat(r.totalAll()).isZero();
        verify(customerReader).findVehicleRows(SHOP, true);
    }
}
