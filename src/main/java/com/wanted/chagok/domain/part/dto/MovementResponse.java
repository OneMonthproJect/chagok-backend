package com.wanted.chagok.domain.part.dto;

import com.wanted.chagok.domain.part.entity.Quantity;
import com.wanted.chagok.domain.part.entity.StockMovement;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 81·82 응답의 {@code Movement} (chagok-docs#335 계약 2장). {@code staffName}은 account에서 받은 이름(비활성 직원 포함).
 * 차량·방문({@code vehicleId}·{@code plateNumber}·{@code visitKey})은 정비 사용(2차)에서만 채워진다.
 */
public record MovementResponse(
    long movementId,
    String type,
    BigDecimal delta,
    BigDecimal beforeQuantity,
    BigDecimal afterQuantity,
    String staffName,
    Long vehicleId,
    String plateNumber,
    String visitKey,
    String memo,
    LocalDateTime createdAt
) {
    // LIMIT: plateNumber는 정비 사용 이동(2차, customer.api 차량 번호)이 생길 때 채운다. 1차의 이동은 모두 차량이 없다
    public static MovementResponse from(StockMovement m, String staffName) {
        return new MovementResponse(m.getId(), m.getType().name(), Quantity.plain(m.getDelta()),
            Quantity.plain(m.getBeforeQuantity()), Quantity.plain(m.getAfterQuantity()), staffName, m.getVehicleId(), null,
            m.getVisitKey(), m.getMemo(), m.getCreatedAt());
    }
}
