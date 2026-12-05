package com.wanted.chagok.domain.item.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * API 56 새 항목 추가 요청 (P1-보완 03-4, chagok-docs#316, 계약 #317 issuecomment-7343768480). 검증 실패는 400 {@code INVALID_INPUT}
 * + {@code fieldErrors}. 개월·km 문구는 27({@link ItemUpdateRequest})과 같다. {@code code}·{@code shopId}는 받지 않는다(서버가 정함, X8).
 *
 * <p>값 정리: 이름은 앞뒤 공백을 지운 뒤 검증한다(07 3.6 {@code VARCHAR(30)}).
 */
public record ItemCreateRequest(
    @NotBlank(message = "필수 입력입니다.")
    @Size(max = 30, message = "30자 이하로 입력해 주세요.")
    String name,

    @NotNull(message = "필수 입력입니다.")
    @Min(value = 1, message = "1 이상이어야 합니다.")
    @Max(value = Short.MAX_VALUE, message = "32767 이하여야 합니다.")
    Integer cycleMonths,

    @NotNull(message = "필수 입력입니다.")
    @Min(value = 1, message = "1 이상이어야 합니다.")
    Integer cycleKm
) {

    public ItemCreateRequest {
        name = name == null ? null : name.strip();
    }
}
