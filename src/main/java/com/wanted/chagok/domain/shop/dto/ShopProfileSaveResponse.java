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

    /** 대표자 성명·연락처·사업자등록번호는 싣지 않는다 — 로그·예외 메시지로 새지 않게(LoginRequest와 같은 방식, dyk816 리뷰) */
    @Override
    public String toString() {
        return "ShopProfileSaveResponse[shopId=" + shopId + ", profileCompleted=" + profileCompleted + ", version=" + version
            + ", ownerName=***, ownerPhone=***, brn=***, brnCheck=" + brnCheck + "]";
    }
}
