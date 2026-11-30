package com.wanted.chagok.screen.visit.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * API 05 응답 (08 05). {@code phone}은 마스킹한 값이다(08 0.5, F-CUS-07). P1부터 항목에 고객 지표가 붙는다(F-CUS-09, 07과 같은 정의).
 *
 * @param items 최근 등록순. 결과가 없으면 빈 목록
 */
public record CustomerListResponse(
    List<Item> items,
    int page,
    int size,
    long totalElements,
    int totalPages
) {

    /**
     * @param vehicles         차량이 없으면 빈 목록
     * @param lastVisitDate    방문이 없으면 null
     * @param visitCount       방문이 없으면 0
     * @param hasUpcomingCheck 차량이 없거나 모두 여유·미확인이면 false
     */
    public record Item(long customerId, String name, String phone, boolean consent, List<VehicleItem> vehicles,
                       LocalDate lastVisitDate, int visitCount, boolean hasUpcomingCheck) {
    }

    public record VehicleItem(long vehicleId, String plateNumber) {
    }
}
