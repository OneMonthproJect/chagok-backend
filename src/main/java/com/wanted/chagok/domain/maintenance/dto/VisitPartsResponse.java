package com.wanted.chagok.domain.maintenance.dto;

import com.wanted.chagok.domain.part.api.PartUsageRef;
import java.math.BigDecimal;
import java.util.List;

/**
 * API 83·84 응답 (chagok-docs#335 계약 2장): {@code { visitKey, parts: [Usage] }}. 84는 83과 같은 모양이다.
 * {@code Usage} = 요청 한 줄({@code partId}·{@code quantity}·{@code source}) + {@code partNo}·{@code name}·{@code unit}.
 * 사용 부품이 없으면 빈 배열이다. 수량은 JSON 숫자({@code 12}, {@code 3.5})다.
 */
public record VisitPartsResponse(String visitKey, List<Usage> parts) {

    public record Usage(long partId, String partNo, String name, String unit, BigDecimal quantity, String source) {

        static Usage from(PartUsageRef ref) {
            return new Usage(ref.partId(), ref.partNo(), ref.name(), ref.unit(), ref.quantity(), ref.source());
        }
    }

    public static VisitPartsResponse of(String visitKey, List<PartUsageRef> usages) {
        return new VisitPartsResponse(visitKey, usages.stream().map(Usage::from).toList());
    }
}
