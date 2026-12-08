package com.wanted.chagok.domain.shop.dto;

import static com.wanted.chagok.domain.shop.api.ShopInfoRules.BRN_FORMAT;
import static com.wanted.chagok.domain.shop.api.ShopInfoRules.BRN_PATTERN;
import static com.wanted.chagok.domain.shop.api.ShopInfoRules.REQUIRED;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * API 60 요청 (chagok-docs#317 02-2 E): 사업자등록번호 하나. 형식·문구는 32·54와 같다({@code ShopInfoRules} 한 곳). 번호가 URL·접근 로그에
 * 남지 않게 본문으로 받는다.
 */
public record BusinessStatusRequest(
        @NotBlank(message = REQUIRED)
        @Pattern(regexp = BRN_PATTERN, message = BRN_FORMAT)
        String brn) {

    public BusinessStatusRequest {
        brn = brn == null ? null : brn.strip();
    }

    /** 하이픈을 뺀 숫자 10자리 (저장 형식과 같음, 07 3.2). */
    public String digits() {
        return brn.replace("-", "");
    }
}
