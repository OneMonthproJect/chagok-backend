package com.wanted.chagok.domain.customer.repository;

/** {@link VehicleRepository#findVehicleCustomerIds}의 한 행(차량 id, 고객 id). */
public record VehicleCustomerId(long vehicleId, long customerId) {
}
