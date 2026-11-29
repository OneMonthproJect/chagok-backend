package com.wanted.chagok.screen.stats.service;

import com.wanted.chagok.domain.customer.api.CustomerReader;
import com.wanted.chagok.domain.maintenance.api.MaintenanceReader;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.screen.stats.dto.CustomerStatsResponse;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * API 30 신규·재방문 고객 집계 (04 F-STAT-01, 08 8.2). 방문 판정은 {@code maintenance.api} {@code findVisitDates} 한 곳(고객 지표
 * 05·07과 같음, CONVENTIONS 4장 「방문」 행)이고, 여기서는 차량의 방문일을 고객으로 묶어 세기만 한다. 재방문 = 기간 안 방문 + {@code from}
 * 이전 방문(04 원문, chagok-docs#216 PM 채택안).
 */
@Service
@Transactional(readOnly = true)
public class CustomerStatsService {

    private final CustomerReader customerReader;
    private final MaintenanceReader maintenanceReader;

    public CustomerStatsService(CustomerReader customerReader, MaintenanceReader maintenanceReader) {
        this.customerReader = customerReader;
        this.maintenanceReader = maintenanceReader;
    }

    // LIMIT: 정비소의 차량·정비 기록 전부를 읽어 메모리에서 센다(정비소당 기록 수천 건 이하 가정, 07 규모). 느려지면 방문 집계 쿼리로 바꾼다
    public CustomerStatsResponse stats(long shopId, LocalDate from, LocalDate to) {
        if (from.isAfter(to)) {
            throw BusinessException.invalidField("from", "시작일은 종료일보다 늦을 수 없습니다.");
        }
        long newCustomers = customerReader.countRegistered(shopId, from, to);

        Map<Long, Long> customerOfVehicle = customerReader.findVehicleCustomerIds(shopId);
        Map<Long, List<LocalDate>> visitDates = customerOfVehicle.isEmpty()
            ? Map.of() : maintenanceReader.findVisitDates(shopId, customerOfVehicle.keySet());
        Set<Long> visitedInPeriod = new HashSet<>();
        Set<Long> visitedBefore = new HashSet<>();
        visitDates.forEach((vehicleId, dates) -> {
            Long customerId = customerOfVehicle.get(vehicleId);
            for (LocalDate date : dates) {
                if (date.isBefore(from)) {
                    visitedBefore.add(customerId);
                } else if (!date.isAfter(to)) {
                    visitedInPeriod.add(customerId);
                }
            }
        });
        visitedInPeriod.retainAll(visitedBefore);
        return new CustomerStatsResponse(newCustomers, visitedInPeriod.size());
    }
}
