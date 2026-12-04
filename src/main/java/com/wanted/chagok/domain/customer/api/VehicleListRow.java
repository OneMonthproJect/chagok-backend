package com.wanted.chagok.domain.customer.api;

/**
 * 차량 목록(P2-E5 차량 보기, chagok-docs#335) 한 줄의 재료: 차량과 그 고객 (Entity가 아니라 값). 방문·점검 예정 같은 다른 도메인 값은
 * 호출하는 쪽({@code screen/visit})이 붙인다.
 *
 * <p>{@code phone}은 마스킹한 값이다(목록, D-40). {@code active}는 차량 자신의 값이고(04 F-CUS-10), 고객 상태는 {@code customerStatus}다.
 * 비활성 고객의 차량은 화면이 고객 상태를 따라 비활성으로 보인다(04 F-CUS-10, 08 07 {@code vehicles[].active}).
 */
public record VehicleListRow(
    long vehicleId,
    String plateNumber,
    String model,
    Integer modelYear,
    Integer latestMileage,
    boolean active,
    long customerId,
    String customerName,
    CustomerStatus customerStatus,
    String phone
) {
}
