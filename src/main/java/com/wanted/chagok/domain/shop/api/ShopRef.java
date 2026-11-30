package com.wanted.chagok.domain.shop.api;

/**
 * 다른 도메인이 보는 정비소 값 (Entity 아님). 08 01·03의 {@code shopName}과 01 로그인의 정지 확인({@code SHOP_SUSPENDED})에 필요한 것만 둔다.
 *
 * @param suspended 정지된 정비소인가. 정지는 새 로그인만 막는다 — 이미 받은 토큰의 즉시 차단은 P2다 (08 0.6, 05 POL-15)
 */
public record ShopRef(long id, String name, boolean suspended) {
}
