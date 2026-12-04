package com.wanted.chagok.domain.shop.dto;

import static com.wanted.chagok.domain.shop.api.ShopInfoRules.ADDRESS_MAX;
import static com.wanted.chagok.domain.shop.api.ShopInfoRules.ADDRESS_SIZE;
import static com.wanted.chagok.domain.shop.api.ShopInfoRules.BRN_FORMAT;
import static com.wanted.chagok.domain.shop.api.ShopInfoRules.BRN_PATTERN;
import static com.wanted.chagok.domain.shop.api.ShopInfoRules.NAME_MAX;
import static com.wanted.chagok.domain.shop.api.ShopInfoRules.NAME_SIZE;
import static com.wanted.chagok.domain.shop.api.ShopInfoRules.OWNER_NAME_MAX;
import static com.wanted.chagok.domain.shop.api.ShopInfoRules.OWNER_NAME_SIZE;
import static com.wanted.chagok.domain.shop.api.ShopInfoRules.PHONE_FORMAT;
import static com.wanted.chagok.domain.shop.api.ShopInfoRules.PHONE_PATTERN;
import static com.wanted.chagok.domain.shop.api.ShopInfoRules.REQUIRED;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * API 68 요청 (P2-E1 계약 1·2장): 여섯 칸 모두 필수, 앞뒤 공백 제거. 이름·연락처·사업자등록번호·주소의 규칙·문구는 32·54와 같다
 * ({@link com.wanted.chagok.domain.shop.api.ShopInfoRules} 한 곳). 대표자 전화번호는 정비소 연락처와 같은 규칙·문구(제안 기본값 8),
 * 대표자 성명은 1~30자. 그 밖의 필드(상태·정비소 id 등)는 받지 않으므로 보내도 무시된다(08 X8).
 */
public record ShopProfileRequest(
    @NotBlank(message = REQUIRED)
    @Size(max = NAME_MAX, message = NAME_SIZE)
    String name,

    @NotBlank(message = REQUIRED)
    @Pattern(regexp = PHONE_PATTERN, message = PHONE_FORMAT)
    String phone,

    @NotBlank(message = REQUIRED)
    @Size(max = OWNER_NAME_MAX, message = OWNER_NAME_SIZE)
    String ownerName,

    @NotBlank(message = REQUIRED)
    @Pattern(regexp = PHONE_PATTERN, message = PHONE_FORMAT)
    String ownerPhone,

    @NotBlank(message = REQUIRED)
    @Pattern(regexp = BRN_PATTERN, message = BRN_FORMAT)
    String brn,

    @NotBlank(message = REQUIRED)
    @Size(max = ADDRESS_MAX, message = ADDRESS_SIZE)
    String shopAddress,

    @NotNull(message = REQUIRED)
    Integer version) {

    public ShopProfileRequest {
        name = trim(name);
        phone = trim(phone);
        ownerName = trim(ownerName);
        ownerPhone = trim(ownerPhone);
        brn = trim(brn);
        shopAddress = trim(shopAddress);
    }

    /** 대표자 성명·연락처·사업자등록번호는 싣지 않는다 — 로그·예외 메시지로 새지 않게(LoginRequest와 같은 방식, dyk816 리뷰) */
    @Override
    public String toString() {
        return "ShopProfileRequest[name=" + name + ", ownerName=***, ownerPhone=***, brn=***, version=" + version + "]";
    }

    private static String trim(String value) {
        return value == null ? null : value.strip();
    }
}
