package com.wanted.chagok.domain.part.dto;

import com.wanted.chagok.domain.part.entity.Part;
import com.wanted.chagok.domain.part.entity.Quantity;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 75·76·77~81 응답의 {@code Part} (chagok-docs#335 계약 2장). 금액 필드는 없다(#315 ②). {@code stockStatus}는 서버가 판정한다.
 * 수량은 JSON 숫자(확정값 7), 선택 칸은 값이 없으면 {@code null}.
 */
public record PartResponse(
    long partId,
    String partNo,
    String name,
    String category,
    String manufacturer,
    String spec,
    String unit,
    BigDecimal currentQuantity,
    BigDecimal safetyQuantity,
    String stockStatus,
    String location,
    String supplierName,
    LocalDateTime lastInAt,
    LocalDateTime lastUsedAt,
    boolean active,
    int version
) {
    public static PartResponse from(Part p) {
        return new PartResponse(p.getId(), p.getPartNo(), p.getName(), p.getCategory().name(), p.getManufacturer(),
            p.getSpec(), p.getUnit().name(), Quantity.plain(p.getCurrentQuantity()), Quantity.plain(p.getSafetyQuantity()),
            p.stockStatus().name(), p.getLocation(), p.getSupplierName(), p.getLastInAt(), p.getLastUsedAt(), p.isActive(),
            p.getVersion());
    }
}
