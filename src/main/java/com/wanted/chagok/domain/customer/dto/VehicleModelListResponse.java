package com.wanted.chagok.domain.customer.dto;

import java.time.LocalDateTime;
import java.util.List;

/**
 * API 61 응답 (chagok-docs#317 issuecomment-7364602686): 그 정비소에 등록된 차종 묶음. 차종 밖의 값(차량번호·고객·id)은 싣지 않는다.
 * {@code items}는 최대 300개, {@code totalModels}는 전체 묶음 수.
 */
public record VehicleModelListResponse(List<Item> items, long totalModels) {

    public record Item(String model, long vehicleCount, LocalDateTime lastRegisteredAt) {
    }
}
