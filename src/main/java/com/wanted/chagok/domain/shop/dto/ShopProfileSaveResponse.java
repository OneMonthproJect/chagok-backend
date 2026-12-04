package com.wanted.chagok.domain.shop.dto;

import java.util.List;

/**
 * API 68 응답: 67과 같은 {@code ShopProfile}에 {@code brnCheck}를 붙인다(사업자등록번호를 바꾸지 않았으면 null, 제안 기본값 4).
 * 화면은 이 응답으로 바꾸고 다시 읽지 않아도 된다(계약 4장).
 */
public record ShopProfileSaveResponse(long shopId, String name, String phone, String ownerName, String ownerPhone, String brn,
                                      String shopAddress, boolean profileCompleted, List<String> missingFields, int version,
                                      ShopTodayResponse today, BrnCheck brnCheck) {

    public static ShopProfileSaveResponse of(ShopProfileResponse p, BrnCheck brnCheck) {
        return new ShopProfileSaveResponse(p.shopId(), p.name(), p.phone(), p.ownerName(), p.ownerPhone(), p.brn(), p.shopAddress(),
            p.profileCompleted(), p.missingFields(), p.version(), p.today(), brnCheck);
    }
}
