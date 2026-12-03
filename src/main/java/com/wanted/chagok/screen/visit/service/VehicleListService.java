package com.wanted.chagok.screen.visit.service;

import com.wanted.chagok.domain.customer.api.CustomerReader;
import com.wanted.chagok.domain.customer.api.VehicleListRow;
import com.wanted.chagok.domain.maintenance.api.MaintenanceReader;
import com.wanted.chagok.global.web.PageLimit;
import com.wanted.chagok.global.web.PageSlice;
import com.wanted.chagok.global.web.SortSpec;
import com.wanted.chagok.global.web.SortSpec.Direction;
import com.wanted.chagok.screen.visit.dto.VehicleListResponse;
import com.wanted.chagok.screen.visit.service.ItemStatusService.StatusCount;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 차량 목록 (P2-E5 S-05 「차량」 보기, chagok-docs#335 규약 3장 — API 번호 ❓). 고객을 고르지 않고 정비소 차량을 한 목록으로 본다.
 * 차량·고객은 {@code customer.api}, 방문일은 {@code maintenance.api}, 다음 정비일은 {@link ItemStatusService#countStatuses}(API 10과 같은 계산)가 준다.
 *
 * <p>검색({@code q}: 차량번호·차종·고객 이름, 공백·하이픈·대소문자 무시)·정렬은 대상 전체에 한 뒤 쪽을 자른다({@link PageSlice}). 값 없음은
 * 맨 뒤, 같은 값은 차량 id 내림차순({@link SortSpec}). 방문일은 방문 값으로 정렬할 때만 전체를 읽고, 다음 정비일은 그 값으로 정렬할 때만
 * 전체를 계산한다. 그 밖에는 자른 쪽의 차량만 읽는다.
 */
@Service
@Transactional(readOnly = true)
public class VehicleListService {

    /** 정렬 필드 → 기본 방향 (규약 3장). {@code createdAt}은 차량 id 순서와 같다(05와 같은 방식). */
    public static final Map<String, Direction> SORTS = sorts();
    public static final String DEFAULT_SORT = "createdAt";
    private static final Set<String> BY_VISIT = Set.of("lastVisitDate", "maintenanceCount");

    private final CustomerReader customerReader;
    private final MaintenanceReader maintenanceReader;
    private final ItemStatusService itemStatusService;

    public VehicleListService(CustomerReader customerReader, MaintenanceReader maintenanceReader,
                              ItemStatusService itemStatusService) {
        this.customerReader = customerReader;
        this.maintenanceReader = maintenanceReader;
        this.itemStatusService = itemStatusService;
    }

    public VehicleListResponse list(long shopId, String q, PageLimit limit, boolean includeInactive, SortSpec sort) {
        List<VehicleListRow> all = customerReader.findVehicleRows(shopId, includeInactive);
        String keyword = normalize(q);
        List<VehicleListRow> matched = keyword.isEmpty() ? all
            : all.stream().filter(v -> matches(v, keyword)).toList();
        List<Long> matchedIds = ids(matched);

        Map<Long, List<LocalDate>> allVisitDates = BY_VISIT.contains(sort.field())
            ? (matchedIds.isEmpty() ? Map.of() : maintenanceReader.findVisitDates(shopId, matchedIds)) : null;
        Map<Long, StatusCount> allCounts = "nextDueDate".equals(sort.field())
            ? itemStatusService.countStatuses(shopId, matchedIds) : null;

        List<VehicleListRow> sorted = matched.stream()
            .sorted(sort.comparator(v -> key(sort.field(), v, allVisitDates, allCounts), VehicleListRow::vehicleId))
            .toList();
        PageSlice<VehicleListRow> slice = PageSlice.of(sorted, limit);

        List<Long> pageIds = ids(slice.items());
        Map<Long, List<LocalDate>> visitDates = allVisitDates != null ? allVisitDates
            : pageIds.isEmpty() ? Map.of() : maintenanceReader.findVisitDates(shopId, pageIds);
        Map<Long, StatusCount> counts = allCounts != null ? allCounts : itemStatusService.countStatuses(shopId, pageIds);
        List<VehicleListResponse.Item> items = slice.items().stream()
            .map(v -> toItem(v, visitDates.getOrDefault(v.vehicleId(), List.of()), counts.get(v.vehicleId())))
            .toList();
        return new VehicleListResponse(items, slice.page(), slice.size(), slice.totalElements(), slice.totalPages(),
            all.size());
    }

    @SuppressWarnings("rawtypes")
    private static Comparable key(String field, VehicleListRow v, Map<Long, List<LocalDate>> visitDates,
                                  Map<Long, StatusCount> counts) {
        return switch (field) {
            case "createdAt" -> v.vehicleId();
            case "plateNumber" -> v.plateNumber();
            case "modelYear" -> v.modelYear();
            case "latestMileage" -> v.latestMileage();
            case "lastVisitDate" -> lastVisit(visitDates.getOrDefault(v.vehicleId(), List.of()));
            case "maintenanceCount" -> visitDates.getOrDefault(v.vehicleId(), List.of()).size();
            case "nextDueDate" -> {
                StatusCount c = counts.get(v.vehicleId());
                yield c == null ? null : c.nextDueDate();
            }
            default -> throw new IllegalStateException("정렬 필드: " + field);
        };
    }

    private static VehicleListResponse.Item toItem(VehicleListRow v, List<LocalDate> visits, StatusCount count) {
        return new VehicleListResponse.Item(v.vehicleId(), v.plateNumber(), v.model(), v.modelYear(), v.latestMileage(),
            v.active(), v.customerId(), v.customerName(), v.phone(), lastVisit(visits), visits.size(),
            count == null ? null : count.nextDueDate());
    }

    private static LocalDate lastVisit(List<LocalDate> dates) {
        return dates.stream().filter(Objects::nonNull).max(LocalDate::compareTo).orElse(null);
    }

    /** 05 검색과 같은 정규화(공백·하이픈 무시)에 대소문자 무시를 더한다(차종 영문). */
    static String normalize(String value) {
        return value == null ? "" : value.replaceAll("[\\s-]+", "").toLowerCase(Locale.ROOT);
    }

    private static boolean matches(VehicleListRow v, String keyword) {
        return normalize(v.plateNumber()).contains(keyword) || normalize(v.model()).contains(keyword)
            || normalize(v.customerName()).contains(keyword);
    }

    private static List<Long> ids(List<VehicleListRow> rows) {
        return rows.stream().map(VehicleListRow::vehicleId).toList();
    }

    private static Map<String, Direction> sorts() {
        Map<String, Direction> m = new LinkedHashMap<>();
        m.put("createdAt", Direction.DESC);
        m.put("lastVisitDate", Direction.DESC);
        m.put("modelYear", Direction.DESC);
        m.put("latestMileage", Direction.DESC);
        m.put("maintenanceCount", Direction.DESC);
        m.put("nextDueDate", Direction.ASC);
        m.put("plateNumber", Direction.ASC);
        return Map.copyOf(m);
    }
}
