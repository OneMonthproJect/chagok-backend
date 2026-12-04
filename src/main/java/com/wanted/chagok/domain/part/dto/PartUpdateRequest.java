package com.wanted.chagok.domain.part.dto;

import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;

/**
 * 78 부품 정보 수정 요청 (chagok-docs#335 계약 2장, 빈칸 확정 8·11). 보낸 칸만 바꾼다: 보내지 않거나 {@code null}이면 그대로,
 * 선택 칸(제조사·규격·보관 위치·공급업체)의 {@code ""}는 비움(08 19·37·40 PATCH 관례). 필수 칸(품번·이름·분류)의 {@code ""}는 400.
 * {@code unit}·{@code initialQuantity}는 바꿀 수 없어 오면 400 그 칸이다(조용히 무시하지 않는다).
 *
 * 바꿀 칸이 하나도 없으면 400 {@code body}, 보낸 값이 모두 지금과 같으면 200이고 {@code version}은 그대로다(chagok-docs#352 ❓1 결정).
 *
 * @param version 76 응답의 {@code version}. 서버 값과 다른 숫자는 409 {@code CONCURRENT_MODIFICATION}
 */
public record PartUpdateRequest(
    String partNo,
    String name,
    String category,
    String manufacturer,
    String spec,
    BigDecimal safetyQuantity,
    String location,
    String supplierName,
    Object unit,
    Object initialQuantity,
    @NotNull(message = "필수 입력입니다.")
    Integer version
) {

    /** 바꿀 칸(고칠 수 있는 8칸과 바꿀 수 없는 2칸)이 하나도 없다 — {@code version}만 보냄. 400 {@code body}(08 27·19 R14 선례, chagok-docs#352 ❓1) */
    public boolean isEmpty() {
        return partNo == null && name == null && category == null && manufacturer == null && spec == null
            && safetyQuantity == null && location == null && supplierName == null && unit == null && initialQuantity == null;
    }
}
