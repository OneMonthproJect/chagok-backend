package com.wanted.chagok.screen.visit.dto;

import com.wanted.chagok.domain.customer.api.CustomerStatus;
import java.time.LocalDate;
import java.util.List;

/**
 * API 05 응답 (08 05). {@code phone}은 마스킹한 값이다(08 0.5, F-CUS-07). P1부터 항목에 고객 지표가 붙는다(F-CUS-09, 07과 같은 정의).
 *
 * @param items    {@code sort} 순서(기본 최근 등록순, P2-E5). 결과가 없으면 빈 목록
 * @param page     실제 쪽. 요청 쪽이 마지막 쪽보다 크면 마지막 쪽 (P2-E5)
 * @param totalAll (P2-E5) 검색어 없이 그 목록({@code includeInactive} 같음)의 전체 고객 수 — 「데이터 없음」과 「검색 결과 없음」 구분
 */
public record CustomerListResponse(
    List<Item> items,
    int page,
    int size,
    long totalElements,
    int totalPages,
    long totalAll
) {

    /** 검색어가 없을 때처럼 {@code totalAll = totalElements}. */
    public CustomerListResponse(List<Item> items, int page, int size, long totalElements, int totalPages) {
        this(items, page, size, totalElements, totalPages, totalElements);
    }

    /**
     * @param vehicles         차량이 없으면 빈 목록
     * @param lastVisitDate    방문이 없으면 null
     * @param visitCount       방문이 없으면 0
     * @param hasUpcomingCheck 차량이 없거나 모두 여유·미확인이면 false
     * @param status           (P1, D-56) 고객 상태 ACTIVE·INACTIVE (익명화 고객은 목록에 나오지 않는다)
     */
    public record Item(long customerId, String name, String phone, boolean consent, List<VehicleItem> vehicles,
                       LocalDate lastVisitDate, int visitCount, boolean hasUpcomingCheck, CustomerStatus status) {
    }

    public record VehicleItem(long vehicleId, String plateNumber) {
    }
}
