package com.wanted.chagok.screen.admin.dto;

import com.wanted.chagok.domain.shop.api.ShopInfoRules;
import com.wanted.chagok.global.validation.LoginIdRule;
import com.wanted.chagok.global.validation.PasswordRule;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * API 32 요청 (08 8.1 32, D-60·D-73): 정비소 개설 + 사장 계정 발급. 정비소 {@code name}·{@code phone}·{@code brn}·{@code shopAddress}와
 * {@code owner.name}은 앞뒤 공백을 뺀 값으로 검증·저장한다. 한 칸에는 문구 하나만 나가게 하려고 「필수」와 「형식」을 겹치지 않는다(빈 값이면 필수
 * 문구만). 정비소 네 칸의 규칙·문구는 정보 수정(54)과 같은 {@link ShopInfoRules} 한 곳이다. 어긋난 칸의 {@code fieldErrors} 이름은 {@code owner} 안이면 {@code owner.loginId} 같은 점 경로다. 임시 비밀번호 원문은
 * {@code toString}에도 남기지 않는다.
 *
 * @param brn 하이픈을 뺀 뒤 숫자 10자리여야 한다(체크섬은 보지 않는다). 저장 형식은 하이픈을 뺀 숫자다(shop 도메인)
 */
public record ShopOpenRequest(
        @NotBlank(message = ShopInfoRules.REQUIRED)
        @Size(max = ShopInfoRules.NAME_MAX, message = ShopInfoRules.NAME_SIZE)
        String name,
        @NotBlank(message = ShopInfoRules.REQUIRED)
        @Pattern(regexp = ShopInfoRules.PHONE_PATTERN, message = ShopInfoRules.PHONE_FORMAT)
        String phone,
        @NotBlank(message = ShopInfoRules.REQUIRED)
        @Pattern(regexp = ShopInfoRules.BRN_PATTERN, message = ShopInfoRules.BRN_FORMAT)
        String brn,
        @NotBlank(message = ShopInfoRules.REQUIRED)
        @Size(max = ShopInfoRules.ADDRESS_MAX, message = ShopInfoRules.ADDRESS_SIZE)
        String shopAddress,
        @NotNull(message = "필수 입력입니다.")
        @Valid
        Owner owner) {

    public ShopOpenRequest {
        name = trim(name);
        phone = trim(phone);
        brn = trim(brn);
        shopAddress = trim(shopAddress);
    }

    /** 사장 계정 칸. 아이디·비밀번호 규칙은 26과 같은 {@link LoginIdRule}·{@link PasswordRule}이다. */
    public record Owner(
            @NotNull(message = "필수 입력입니다.")
            @LoginIdRule
            String loginId,
            @NotBlank(message = "필수 입력입니다.")
            @Size(max = 50, message = "1~50자로 입력해 주세요.")
            String name,
            @NotNull(message = "필수 입력입니다.")
            @PasswordRule
            String temporaryPassword) {

        public Owner {
            name = trim(name);
        }

        @Override
        public String toString() {
            return "Owner[loginId=" + loginId + ", name=" + name + ", temporaryPassword=***]";
        }
    }

    private static String trim(String value) {
        return value == null ? null : value.strip();
    }
}
