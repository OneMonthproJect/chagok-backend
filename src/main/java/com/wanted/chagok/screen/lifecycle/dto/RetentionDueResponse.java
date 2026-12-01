package com.wanted.chagok.screen.lifecycle.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * API 48 응답 (08 8.4). 쪽 나누기 목록이다(08 0.2). {@code name}은 마스킹하지 않는다(08 8장 표).
 *
 * @param items 기준일 오름차순, 같으면 고객 id 오름차순. 결과가 없으면 빈 목록
 */
public record RetentionDueResponse(
    List<Item> items,
    int page,
    int size,
    long totalElements,
    int totalPages
) {

    /**
     * @param lastVisitDate 그 고객 차량들의 마지막 방문일(외부 기록만 있는 방문 제외). 방문이 없으면 null
     * @param baseDate      기준일. {@code lastVisitDate}, 그것이 null이면 고객 등록일이라 항상 값이 있다
     * @param vehicles      차량이 없으면 빈 목록
     */
    public record Item(long customerId, String name, LocalDate lastVisitDate, LocalDate baseDate,
                       List<VehicleItem> vehicles) {
    }

    public record VehicleItem(long vehicleId, String plateNumber) {
    }
}
