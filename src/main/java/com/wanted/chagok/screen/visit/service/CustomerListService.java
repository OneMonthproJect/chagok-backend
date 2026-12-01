package com.wanted.chagok.screen.visit.service;

import com.wanted.chagok.domain.customer.api.CustomerPage;
import com.wanted.chagok.domain.customer.api.CustomerReader;
import com.wanted.chagok.domain.maintenance.api.MaintenanceReader;
import com.wanted.chagok.global.web.PageLimit;
import com.wanted.chagok.screen.visit.dto.CustomerListResponse;
import com.wanted.chagok.screen.visit.service.ItemStatusService.StatusCount;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * API 05 고객 검색·목록 (04 F-CUS-01·F-CUS-09, 08 05, D-80). 검색·쪽 나누기·마스킹은 {@code customer.api}가 하고, 여기서는 그 쪽의
 * 차량들로 고객 지표({@link CustomerMetrics})를 더한다. 방문일·도래 수는 쪽 하나의 차량을 묶어 한 번씩만 읽는다(고객마다 부르지 않음).
 */
@Service
@Transactional(readOnly = true)
public class CustomerListService {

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
        CustomerPage page = customerReader.search(shopId, q, limit, includeInactive);
        List<Long> vehicleIds = page.items().stream()
            .flatMap(c -> c.vehicles().stream())
            .map(CustomerPage.VehicleItem::vehicleId)
            .toList();
        Map<Long, List<LocalDate>> visitDates = vehicleIds.isEmpty()
            ? Map.of() : maintenanceReader.findVisitDates(shopId, vehicleIds);
        Map<Long, StatusCount> counts = itemStatusService.countStatuses(shopId, vehicleIds);

        List<CustomerListResponse.Item> items = page.items().stream()
            .map(c -> {
                List<Long> ids = c.vehicles().stream().map(CustomerPage.VehicleItem::vehicleId).toList();
                CustomerMetrics m = CustomerMetrics.of(ids, visitDates, counts);
                return new CustomerListResponse.Item(c.customerId(), c.name(), c.phone(), c.consent(),
                    c.vehicles().stream()
                        .map(v -> new CustomerListResponse.VehicleItem(v.vehicleId(), v.plateNumber()))
                        .toList(),
                    m.lastVisitDate(), m.visitCount(), m.hasUpcomingCheck(), c.status());
            })
            .toList();
        return new CustomerListResponse(items, page.page(), page.size(), page.totalElements(), page.totalPages());
    }
}
