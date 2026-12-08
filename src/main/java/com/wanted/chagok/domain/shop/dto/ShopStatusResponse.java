package com.wanted.chagok.domain.shop.dto;

import com.wanted.chagok.domain.shop.entity.Shop;

/** API 33·34 응답 (08 8.1 33·34): {@code { shopId, status }}. */
public record ShopStatusResponse(long shopId, String status) {

    public static ShopStatusResponse from(Shop shop) {
        return new ShopStatusResponse(shop.getId(), shop.getStatus());
    }
}
