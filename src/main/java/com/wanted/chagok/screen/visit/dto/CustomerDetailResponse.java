package com.wanted.chagok.screen.visit.dto;

import com.wanted.chagok.domain.customer.api.CustomerStatus;
import java.time.LocalDate;
import java.util.List;

/**
 * API 07 고객 상세 응답 (08 07). {@code phone}은 P0-핵심에서 전체 번호다(D-40). 차량마다 {@code dueCount}·{@code soonCount}는
 * 오늘(서버 {@code Clock}) 기준, 그 정비소가 쓰는 항목 중 도래·임박인 항목의 수이고 API 10을 주행거리 없이 부른 결과와 같은 기준이다.
 *
 * @param status   (P1, D-56) 고객 상태 ACTIVE·INACTIVE·ANONYMIZED. 비활성 고객의 차량도 화면에서는 비활성으로 보인다(04 F-CUS-10)
 * @param version  고객 수정(22) 요청에 그대로 보내는 번호 (07 응답. 차량 목록 {@code vehicles[]}에는 없다)
 * @param lastVisitDate    (P1) 고객 지표, 방문이 없으면 null (F-CUS-09, 05와 같은 계산)
 * @param visitCount       (P1) 방문 수, 없으면 0
 * @param hasUpcomingCheck (P1) 어느 차량이든 {@code dueCount + soonCount > 0}
 * @param noShowCount      (P2-B2a) 그 고객 모든 차량(비활성 포함)의 최근 12개월 노쇼 횟수, 항상 값이 있다(0 포함)
 * @param vehicles 차량 id 오름차순, 차량이 없으면 빈 목록
 */
public record CustomerDetailResponse(
    long customerId,
    String name,
    String phone,
    boolean consent,
    int version,
    LocalDate lastVisitDate,
    int visitCount,
    boolean hasUpcomingCheck,
    int noShowCount,
    CustomerStatus status,
    List<Vehicle> vehicles
) {

    /** {@code modelYear}·{@code latestMileage}는 비어 있을 수 있다(07 3.5). */
    public record Vehicle(
        long vehicleId,
        String plateNumber,
        String model,
        Integer modelYear,
        Integer latestMileage,
        boolean active,
        int dueCount,
        int soonCount
    ) {
    }
}
