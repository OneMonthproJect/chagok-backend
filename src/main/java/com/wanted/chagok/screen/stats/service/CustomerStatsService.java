package com.wanted.chagok.screen.stats.service;

import com.wanted.chagok.domain.customer.api.CustomerReader;
import com.wanted.chagok.domain.maintenance.api.MaintenanceReader;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.validation.QueryDateRange;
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
 *
 * <p>P1-보완 04(API 58 운영 분석)의 방문·재방문 지표도 {@link #visitStats} 한 곳을 쓴다 — 30과 58의 재방문 수가 늘 같다
 * (P2-A4 운영 리포트와 공통 산식, chagok-docs#317 issuecomment-7344348004).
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

    public CustomerStatsResponse stats(long shopId, LocalDate from, LocalDate to) {
        // 신규 고객 수는 [from 00:00, to + 1일 00:00)로 쿼리한다 — DB로 바꿀 수 없는 날짜면 쿼리 전에 400(500 방지)
        QueryDateRange.require("from", from);
        QueryDateRange.require("to", to);
        if (from.isAfter(to)) {
            throw BusinessException.invalidField("from", "시작일은 종료일보다 늦을 수 없습니다.");
        }
        long newCustomers = customerReader.countRegistered(shopId, from, to);
        return new CustomerStatsResponse(newCustomers, visitStats(shopId, from, to).returningCustomers());
    }

    /**
     * 기간 안 방문 지표 한 벌. 방문 = {@code findVisitDates}의 날짜 하나(서로 다른 visit_key, 외부만 있는 방문 제외).
     *
     * @return 방문 횟수·방문 차량 수·방문 고객 수·재방문 고객 수(기간 안 방문 + {@code from} 이전 방문)
     */
    // LIMIT: 정비소의 차량·정비 기록 전부를 읽어 메모리에서 센다(정비소당 기록 수천 건 이하 가정, 07 규모). 느려지면 방문 집계 쿼리로 바꾼다
    public VisitStats visitStats(long shopId, LocalDate from, LocalDate to) {
        Map<Long, Long> customerOfVehicle = customerReader.findVehicleCustomerIds(shopId);
        Map<Long, List<LocalDate>> visitDates = customerOfVehicle.isEmpty()
            ? Map.of() : maintenanceReader.findVisitDates(shopId, customerOfVehicle.keySet());
        return visitStats(from, to, customerOfVehicle, visitDates);
    }

    /**
     * 같은 계산을 이미 읽어 둔 차량·고객 맵과 방문일로 한다(운영 분석 58이 이번·직전 기간을 한 번의 읽기로 계산한다). 읽기는 하지 않는다.
     */
    public VisitStats visitStats(LocalDate from, LocalDate to, Map<Long, Long> customerOfVehicle, Map<Long, List<LocalDate>> visitDates) {
        Set<Long> visitedInPeriod = new HashSet<>();
        Set<Long> visitedBefore = new HashSet<>();
        Set<Long> vehiclesInPeriod = new HashSet<>();
        long[] visits = {0};
        visitDates.forEach((vehicleId, dates) -> {
            Long customerId = customerOfVehicle.get(vehicleId);
            for (LocalDate date : dates) {
                if (date.isBefore(from)) {
                    visitedBefore.add(customerId);
                } else if (!date.isAfter(to)) {
                    visitedInPeriod.add(customerId);
                    vehiclesInPeriod.add(vehicleId);
                    visits[0]++;
                }
            }
        });
        Set<Long> returning = new HashSet<>(visitedInPeriod);
        returning.retainAll(visitedBefore);
        return new VisitStats(visits[0], vehiclesInPeriod.size(), visitedInPeriod.size(), returning.size());
    }

    /** {@link #visitStats}의 결과. 고객 수·차량 수·방문 횟수를 섞지 않는다. */
    public record VisitStats(long visits, long visitedVehicles, long visitedCustomers, long returningCustomers) {
    }
}
