package com.wanted.chagok.domain.shop.dto;

import static com.wanted.chagok.domain.shop.api.ShopInfoRules.ADDRESS_MAX;
import static com.wanted.chagok.domain.shop.api.ShopInfoRules.ADDRESS_SIZE;
import static com.wanted.chagok.domain.shop.api.ShopInfoRules.BRN_FORMAT;
import static com.wanted.chagok.domain.shop.api.ShopInfoRules.BRN_PATTERN;
import static com.wanted.chagok.domain.shop.api.ShopInfoRules.NAME_MAX;
import static com.wanted.chagok.domain.shop.api.ShopInfoRules.NAME_SIZE;
import static com.wanted.chagok.domain.shop.api.ShopInfoRules.PHONE_FORMAT;
import static com.wanted.chagok.domain.shop.api.ShopInfoRules.PHONE_PATTERN;
import static com.wanted.chagok.domain.shop.api.ShopInfoRules.REQUIRED;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * API 54 요청 (chagok-docs#301, D-70 예외 chagok-docs#296): 정비소 정보 네 칸 + 53이 준 사업장정보 {@code version}(D-104), 모두 필수. 검증·앞뒤 공백 제거·문구는 32와 같다
 * ({@link com.wanted.chagok.domain.shop.api.ShopInfoRules} 한 곳). 이 네 칸 밖의 필드(상태·id·생성일·계정 등)는 받지 않으므로 보내도
 * 무시된다(08 X8과 같은 방식).
 */
public record ShopInfoUpdateRequest(
        @NotBlank(message = REQUIRED)
        @Size(max = NAME_MAX, message = NAME_SIZE)
        String name,
        @NotBlank(message = REQUIRED)
        @Pattern(regexp = PHONE_PATTERN, message = PHONE_FORMAT)
        String phone,
        @NotBlank(message = REQUIRED)
        @Pattern(regexp = BRN_PATTERN, message = BRN_FORMAT)
        String brn,
        @NotBlank(message = REQUIRED)
        @Size(max = ADDRESS_MAX, message = ADDRESS_SIZE)
        String shopAddress,
        @NotNull(message = REQUIRED)
        Integer version) {

    public ShopInfoUpdateRequest {
        name = trim(name);
        phone = trim(phone);
        brn = trim(brn);
        shopAddress = trim(shopAddress);
    }

    private static String trim(String value) {
        return value == null ? null : value.strip();
    }
}
