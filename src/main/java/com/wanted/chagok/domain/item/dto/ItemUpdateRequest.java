package com.wanted.chagok.domain.item.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/**
 * API 27 요청 (08 8장 27). 보낸 필드만 바꾼다(없거나 null이면 그대로). 개월·km는 0보다 크다(07 3.6).
 * 상한은 DB 타입 한계(SMALLINT·INT)까지다.
 */
public record ItemUpdateRequest(
    @Min(value = 1, message = "1 이상이어야 합니다.")
    @Max(value = Short.MAX_VALUE, message = "32767 이하여야 합니다.")
    Integer cycleMonths,
    @Min(value = 1, message = "1 이상이어야 합니다.")
    Integer cycleKm,
    Boolean active
) {

    public boolean isEmpty() {
        return cycleMonths == null && cycleKm == null && active == null;
    }
}
