package com.wanted.chagok.domain.shop.api;

/**
 * 다른 도메인이 보는 정비소 값 (Entity 아님). 08 01·03의 {@code shopName}, 01 로그인의 정지 확인({@code SHOP_SUSPENDED}), 문자 초안(API 28)의 정비소명·정비소 연락처에 필요한 것만 둔다.
 *
 * @param phone     정비소 연락처 (07 3.2 {@code shop.phone}). 문자 초안의 문의·수신거부 안내에 쓴다 (04 F-CON-01)
 * @param suspended 정지된 정비소인가. 정지하면 새 로그인과 이미 받은 토큰의 요청을 모두 막는다 (08 0.6, 05 POL-15)
 * @param profileCompleted 사업장 필수정보(6칸 + 7개 요일)를 다 채웠는가 (P2-E1). 03 {@code shopProfileRequired}와 08 0.6 새 5번이 이 값을 본다
 */
public record ShopRef(long id, String name, String phone, boolean suspended, boolean profileCompleted) {
}
