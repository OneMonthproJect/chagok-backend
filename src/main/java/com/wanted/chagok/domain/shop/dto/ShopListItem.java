package com.wanted.chagok.domain.shop.dto;

import com.wanted.chagok.domain.shop.entity.Shop;
import java.time.LocalDateTime;

/**
 * API 31 응답의 한 줄 (08 8.1 31): {@code { shopId, name, status, createdAt }}. 연락처·사업자등록번호·주소·사장 정보·정비소 안의 숫자는
 * 싣지 않는다.
 */
public record ShopListItem(long shopId, String name, String status, LocalDateTime createdAt) {

    public static ShopListItem from(Shop shop) {
        return new ShopListItem(shop.getId(), shop.getName(), shop.getStatus(), shop.getCreatedAt());
    }
}
