package com.wanted.chagok.screen.lifecycle.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * API 48 응답 (08 8.4). 쪽 나누기 목록이다(08 0.2). {@code name}은 마스킹하지 않는다(08 8장 표).
 *
 * @param items    {@code sort} 순서(기본 기준일 오름차순), 같은 값은 고객 id 오름차순. 결과가 없으면 빈 목록
 * @param page     실제 쪽. 요청 쪽이 마지막 쪽보다 크면 마지막 쪽 (P2-E5)
 * @param totalAll (P2-E5) 검색어 없이 보관 기간이 지난 고객 전체 수
 * @param criteria (P2-E5) 선정 기준 — 화면의 기준 설명은 이 값으로 쓴다(화면에서 날짜를 다시 계산하지 않는다)
 */
public record RetentionDueResponse(
    List<Item> items,
    int page,
    int size,
    long totalElements,
    int totalPages,
    long totalAll,
    Criteria criteria
) {

    /** 선정 기준이 하나뿐이다: 마지막 방문일(없으면 등록일) + 5년 ≤ 오늘 (04 F-CUS-11, 05 POL-42). */
    public static final String BASIS = "LAST_VISIT_OR_REGISTERED";

    /**
     * @param retentionYears 보관 기간(년)
     * @param basis          기준일: {@code LAST_VISIT_OR_REGISTERED} = 마지막 방문일, 방문이 없으면 등록일
     */
    public record Criteria(int retentionYears, String basis) {
    }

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
