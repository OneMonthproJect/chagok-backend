package com.wanted.chagok.screen.visit.dto;

import com.wanted.chagok.domain.customer.api.CustomerStatus;
import java.time.LocalDate;
import java.util.List;

/**
 * 차량 목록 응답 (P2-E5 S-05 「차량」 보기, API 74, chagok-docs#335 규약 3장). 쪽 나누기 다섯 필드 + {@code totalAll}은 05와 같은 뜻이다.
 *
 * @param items    {@code sort} 순서(기본 최근 등록순). 결과가 없으면 빈 목록
 * @param page     실제 쪽. 요청 쪽이 마지막 쪽보다 크면 마지막 쪽
 * @param totalAll 검색어 없이 그 목록({@code includeInactive} 같음)의 전체 차량 수
 */
public record VehicleListResponse(
    List<Item> items,
    int page,
    int size,
    long totalElements,
    int totalPages,
    long totalAll
) {

    /**
     * @param phone            고객 연락처, 마스킹한 값(목록, D-40)
     * @param active           차량 자신의 활성 여부(08 07·09 {@code active}와 같은 뜻)
     * @param customerStatus   고객 상태({@code ACTIVE}·{@code INACTIVE}). 고객이 {@code INACTIVE}면 화면은 차량도 비활성으로 보인다(04 F-CUS-10)
     * @param lastVisitDate    그 차량의 가장 늦은 방문일(05 {@code lastVisitDate}와 같은 판정), 방문이 없으면 null
     * @param visitCount       그 차량의 방문 수(05 {@code visitCount}와 같은 판정을 차량 하나로), 없으면 0
     * @param nextDueDate      그 차량 사용 항목 중 가장 이른 다음 정비일(API 10과 같은 계산), 없으면 null
     */
    public record Item(long vehicleId, String plateNumber, String model, Integer modelYear, Integer latestMileage,
                       boolean active, long customerId, String customerName, CustomerStatus customerStatus, String phone,
                       LocalDate lastVisitDate, int visitCount, LocalDate nextDueDate) {
    }
}
