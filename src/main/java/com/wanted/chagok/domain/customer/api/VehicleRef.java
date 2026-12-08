package com.wanted.chagok.domain.customer.api;

/**
 * 우리 정비소 차량 한 대의 참조 (Entity가 아니라 값). 다른 도메인은 이 값으로만 차량을 안다 (CONVENTIONS 3장).
 *
 * <p>{@code active}는 그 차량 자신의 값이다(고객이 비활성이어도 바뀌지 않는다, 04 F-CUS-10).
 * {@code modelYear}·{@code latestMileage}는 비어 있을 수 있다 (07 3.5, D-58: 정비 시작 때 필수).
 */
public record VehicleRef(
    long vehicleId,
    long customerId,
    String plateNumber,
    String model,
    Integer modelYear,
    Integer latestMileage,
    boolean active
) {

    /** {@code active}를 모르는 호출용: 활성 차량으로 만든다. */
    public VehicleRef(long vehicleId, long customerId, String plateNumber, String model, Integer modelYear,
                      Integer latestMileage) {
        this(vehicleId, customerId, plateNumber, model, modelYear, latestMileage, true);
    }
}
