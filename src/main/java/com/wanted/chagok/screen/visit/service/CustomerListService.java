package com.wanted.chagok.screen.visit.service;

import com.wanted.chagok.domain.customer.api.CustomerPage;
import com.wanted.chagok.domain.customer.api.CustomerReader;
import com.wanted.chagok.domain.maintenance.api.MaintenanceReader;
import com.wanted.chagok.global.web.PageLimit;
import com.wanted.chagok.global.web.PageSlice;
import com.wanted.chagok.global.web.SortSpec;
import com.wanted.chagok.global.web.SortSpec.Direction;
import com.wanted.chagok.screen.visit.dto.CustomerListResponse;
import com.wanted.chagok.screen.visit.service.ItemStatusService.StatusCount;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * API 05 고객 검색·목록 (04 F-CUS-01·F-CUS-09, 08 05, D-80). 검색·마스킹은 {@code customer.api}가 하고, 여기서는 차량들로 고객 지표
 * ({@link CustomerMetrics})를 더한다. 방문일·도래 수는 차량을 묶어 한 번씩만 읽는다(고객마다 부르지 않음).
 *
 * <p>정렬(P2-E5, chagok-docs#335 규약): 기본 {@code createdAt}(등록순)은 지금처럼 DB가 쪽을 나눈다. 그 밖의 키(이름·최근 방문·방문 수·
 * 차량 수·점검 예정일)는 검색 결과 전체를 읽어 메모리에서 정렬한 뒤 쪽을 자른다 — 그래야 2쪽의 순서가 전체 기준이다. 값 없음은 맨 뒤,
 * 같은 값은 고객 id 내림차순({@link SortSpec}).
 */
@Service
@Transactional(readOnly = true)
public class CustomerListService {

    /** 05 정렬 필드 → 기본 방향 (규약 3장 표). */
    public static final Map<String, Direction> SORTS = sorts();
    public static final String DEFAULT_SORT = "createdAt";

    private final CustomerReader customerReader;
    private final MaintenanceReader maintenanceReader;
    private final ItemStatusService itemStatusService;

    public CustomerListService(CustomerReader customerReader, MaintenanceReader maintenanceReader,
                               ItemStatusService itemStatusService) {
        this.customerReader = customerReader;
        this.maintenanceReader = maintenanceReader;
        this.itemStatusService = itemStatusService;
    }

    public CustomerListResponse search(long shopId, String q, PageLimit limit, boolean includeInactive) {
        return search(shopId, q, limit, includeInactive, SortSpec.parse(null, SORTS, DEFAULT_SORT));
    }

    public CustomerListResponse search(long shopId, String q, PageLimit limit, boolean includeInactive, SortSpec sort) {
        boolean hasKeyword = q != null && !q.isBlank();
        if (DEFAULT_SORT.equals(sort.field())) {
            CustomerPage page = customerReader.search(shopId, q, limit, includeInactive, sort.descending());
            long totalAll = hasKeyword ? customerReader.countCustomers(shopId, includeInactive) : page.totalElements();
            return new CustomerListResponse(withMetrics(shopId, page.items()), page.page(), page.size(),
                page.totalElements(), page.totalPages(), totalAll);
        }

        List<CustomerPage.Item> all = customerReader.searchAll(shopId, q, includeInactive);
        List<Long> allVehicleIds = vehicleIds(all);
        // 방문 값으로 정렬할 때만 전체 차량의 방문일을 읽는다. 이름·차량 수 정렬은 자른 쪽의 차량만 읽는다
        boolean byVisit = "lastVisitDate".equals(sort.field()) || "visitCount".equals(sort.field());
        Map<Long, List<LocalDate>> allVisitDates = byVisit && !allVehicleIds.isEmpty()
            ? maintenanceReader.findVisitDates(shopId, allVehicleIds) : Map.of();
        // 점검 예정일 정렬만 전체 차량의 항목 상태가 필요하다. 나머지는 자른 쪽의 차량만 센다
        Map<Long, StatusCount> allCounts = "nextDueDate".equals(sort.field())
            ? itemStatusService.countStatuses(shopId, allVehicleIds) : null;

        Map<Long, CustomerMetrics> metrics = new LinkedHashMap<>();
        for (CustomerPage.Item c : all) {
            metrics.put(c.customerId(), CustomerMetrics.of(ids(c), allVisitDates, allCounts == null ? Map.of() : allCounts));
        }
        Comparator<CustomerPage.Item> order = sort.comparator(c -> key(sort.field(), c, metrics, allCounts),
            CustomerPage.Item::customerId);
        List<CustomerPage.Item> sorted = all.stream().sorted(order).toList();
        PageSlice<CustomerPage.Item> slice = PageSlice.of(sorted, limit);

        List<Long> pageVehicleIds = vehicleIds(slice.items());
        Map<Long, List<LocalDate>> visitDates = byVisit || pageVehicleIds.isEmpty()
            ? allVisitDates : maintenanceReader.findVisitDates(shopId, pageVehicleIds);
        Map<Long, StatusCount> pageCounts = allCounts != null ? allCounts
            : itemStatusService.countStatuses(shopId, pageVehicleIds);
        List<CustomerListResponse.Item> items = slice.items().stream()
            .map(c -> toItem(c, CustomerMetrics.of(ids(c), visitDates, pageCounts)))
            .toList();
        long totalAll = hasKeyword ? customerReader.countCustomers(shopId, includeInactive) : slice.totalElements();
        return new CustomerListResponse(items, slice.page(), slice.size(), slice.totalElements(), slice.totalPages(),
            totalAll);
    }

    /** 쪽 하나의 고객들에 지표를 붙인다(방문일·도래 수 각 1회 묶음 조회). */
    private List<CustomerListResponse.Item> withMetrics(long shopId, List<CustomerPage.Item> customers) {
        List<Long> vehicleIds = vehicleIds(customers);
        Map<Long, List<LocalDate>> visitDates = vehicleIds.isEmpty()
            ? Map.of() : maintenanceReader.findVisitDates(shopId, vehicleIds);
        Map<Long, StatusCount> counts = itemStatusService.countStatuses(shopId, vehicleIds);
        return customers.stream()
            .map(c -> toItem(c, CustomerMetrics.of(ids(c), visitDates, counts)))
            .toList();
    }

    @SuppressWarnings("rawtypes")
    private static Comparable key(String field, CustomerPage.Item c, Map<Long, CustomerMetrics> metrics,
                                  Map<Long, StatusCount> counts) {
        CustomerMetrics m = metrics.get(c.customerId());
        return switch (field) {
            case "name" -> c.name();
            case "lastVisitDate" -> m.lastVisitDate();
            case "visitCount" -> m.visitCount();
            case "vehicleCount" -> c.vehicles().size();
            case "nextDueDate" -> ids(c).stream()
                .map(counts::get)
                .filter(Objects::nonNull)
                .map(StatusCount::nextDueDate)
                .filter(Objects::nonNull)
                .min(LocalDate::compareTo)
                .orElse(null);
            default -> throw new IllegalStateException("정렬 필드: " + field);
        };
    }

    private static CustomerListResponse.Item toItem(CustomerPage.Item c, CustomerMetrics m) {
        return new CustomerListResponse.Item(c.customerId(), c.name(), c.phone(), c.consent(),
            c.vehicles().stream()
                .map(v -> new CustomerListResponse.VehicleItem(v.vehicleId(), v.plateNumber()))
                .toList(),
            m.lastVisitDate(), m.visitCount(), m.hasUpcomingCheck(), c.status());
    }

    private static List<Long> ids(CustomerPage.Item c) {
        return c.vehicles().stream().map(CustomerPage.VehicleItem::vehicleId).toList();
    }

    private static List<Long> vehicleIds(List<CustomerPage.Item> customers) {
        return customers.stream().flatMap(c -> ids(c).stream()).toList();
    }

    private static Map<String, Direction> sorts() {
        Map<String, Direction> m = new LinkedHashMap<>();
        m.put("lastVisitDate", Direction.DESC);
        m.put("createdAt", Direction.DESC);
        m.put("name", Direction.ASC);
        m.put("visitCount", Direction.DESC);
        m.put("vehicleCount", Direction.DESC);
        m.put("nextDueDate", Direction.ASC);
        return Map.copyOf(m);
    }
}
