package com.wanted.chagok.domain.shop.dto;

import java.util.List;

/**
 * API 59 응답 (chagok-docs#317 02-2 D). {@code status}는 {@code OK}(0건 포함)·{@code UNAVAILABLE}(키 없음·장애·시간 초과·응답 해석
 * 불가 — 목록 비움, 건수 0). 쪽 나누기 필드는 05·11과 같은 이름이다.
 */
public record AddressSearchResponse(String status, List<Item> items, int page, int size, long totalElements, long totalPages) {

    public static final String OK = "OK";
    public static final String UNAVAILABLE = "UNAVAILABLE";

    public record Item(String roadAddress, String jibunAddress, String zipCode) {
    }
}
