package com.wanted.chagok.domain.shop.dto;

import com.wanted.chagok.domain.shop.entity.Shop;

/**
 * API 53·54 응답 (chagok-docs#301): {@code { shopId, name, phone, brn, shopAddress, version }}. {@code version}은 사업장정보 version(D-104,
 * 68과 같은 값) — 54가 그대로 돌려보낸다. {@code brn}은 저장 형식(하이픈 없는 숫자 10자리),
 * V2 이전 정비소는 {@code brn}·{@code shopAddress}가 빈 문자열이다(07 3.2). 상태·생성일·계정 정보·정비소 안의 숫자는 싣지 않는다.
 * 서비스 관리자 전용 응답이고, 31 목록에는 이 값들을 넣지 않는다(08 8.1 32).
 */
public record ShopInfoResponse(long shopId, String name, String phone, String brn, String shopAddress, int version) {

    public static ShopInfoResponse from(Shop shop) {
        return new ShopInfoResponse(shop.getId(), shop.getName(), shop.getPhone(), shop.getBrn(), shop.getShopAddress(),
            shop.getProfileVersion());
    }
}
