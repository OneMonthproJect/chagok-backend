package com.wanted.chagok.domain.shop.dto;

import java.util.List;

/**
 * API 67 응답 {@code ShopProfile} (P2-E1 계약 1장). 정비사에게는 {@code ownerName}·{@code ownerPhone}·{@code brn}·{@code shopAddress}·
 * {@code missingFields}가 null이다(대표자 연락처·사업자 정보는 사장만). {@code brn}은 저장 형식(숫자 10자리), 빈 값({@code ""})은 누락이다.
 *
 * @param missingFields 비어 있는 필수 칸({@code ownerName}·{@code ownerPhone}·{@code brn}·{@code shopAddress}·{@code businessHours})
 * @param version       사업장정보 version(68 요청에 그대로 보낸다)
 * @param today         오늘 운영시간. 운영시간 미설정이면 null
 */
public record ShopProfileResponse(long shopId, String name, String phone, String ownerName, String ownerPhone, String brn,
                                  String shopAddress, boolean profileCompleted, List<String> missingFields, int version,
                                  ShopTodayResponse today) {

    /** 대표자 성명·연락처·사업자등록번호는 싣지 않는다 — 로그·예외 메시지로 새지 않게(LoginRequest와 같은 방식, dyk816 리뷰) */
    @Override
    public String toString() {
        return "ShopProfileResponse[shopId=" + shopId + ", profileCompleted=" + profileCompleted + ", version=" + version
            + ", ownerName=***, ownerPhone=***, brn=***]";
    }
}
