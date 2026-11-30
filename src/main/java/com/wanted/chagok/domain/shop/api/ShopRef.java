package com.wanted.chagok.domain.shop.api;

/**
 * 다른 도메인이 보는 정비소 값 (Entity 아님). 08 01·03의 {@code shopName}과 문자 초안(API 28)의 정비소명·정비소 연락처에 필요한 것만 둔다.
 * 정지 상태(P1 {@code SHOP_SUSPENDED})가 필요해지면 그때 메서드·필드를 더한다.
 *
 * @param phone 정비소 연락처 (07 3.2 {@code shop.phone}). 문자 초안의 문의·수신거부 안내에 쓴다 (04 F-CON-01)
 */
public record ShopRef(long id, String name, String phone) {
}
