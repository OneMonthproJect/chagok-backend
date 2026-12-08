package com.wanted.chagok.domain.customer.api;

import java.util.List;

/**
 * 고객 검색 한 쪽 (API 05 재료, {@link CustomerReader#search}). {@code phone}은 마스킹한 값이다(08 0.5, F-CUS-07). 상세(07·09)에서만
 * 전체 번호를 준다. P1부터 05는 {@code screen/visit}이 이 값에 고객 지표를 더해 응답한다(D-80).
 */
public record CustomerPage(
    List<Item> items,
    int page,
    int size,
    long totalElements,
    int totalPages
) {

    /** {@code status}는 {@code ACTIVE}·{@code INACTIVE}다. 익명화 고객은 목록에 나오지 않는다 (08 05). */
    public record Item(long customerId, String name, String phone, boolean consent, List<VehicleItem> vehicles,
                       CustomerStatus status) {

        public Item(long customerId, String name, String phone, boolean consent, List<VehicleItem> vehicles) {
            this(customerId, name, phone, consent, vehicles, CustomerStatus.ACTIVE);
        }
    }

    public record VehicleItem(long vehicleId, String plateNumber) {
    }
}
