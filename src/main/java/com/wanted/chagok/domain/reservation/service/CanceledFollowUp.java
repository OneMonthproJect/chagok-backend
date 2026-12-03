package com.wanted.chagok.domain.reservation.service;

import com.wanted.chagok.domain.reservation.api.ReservationStat;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 「취소 후 미재예약」 판정 한 곳 (P1-보완 04, 57 {@code CANCELED_NOT_REBOOKED}·58 {@code canceledNotRebooked}, chagok-docs#317).
 * 취소 처리 시각(㉑ {@code canceled_at})이 아직 없어 <b>취소된 예약의 예약 시각</b>을 기준으로 한다: 그 차량의 취소 예약 중 가장 늦은 예약 시각
 * 이후(같은 시각 포함)에 취소 아닌 예약도, 그 날짜 이후 방문도 확인되지 않으면 미재예약이다. 같은 정비 목적의 재예약인지는 판단하지 않는다.
 * 방문 날짜는 호출하는 쪽이 {@code maintenance.api findVisitDates}로 넘긴다(이 클래스는 다른 도메인을 모른다).
 * {@code api} 패키지에는 구현을 두지 않으므로(CONVENTIONS 2장) 서비스 패키지의 판정 한 곳이고, 다른 패키지는
 * {@link com.wanted.chagok.domain.reservation.api.ReservationReader#findCanceledNotRebooked}로만 쓴다.
 */
final class CanceledFollowUp {

    private CanceledFollowUp() {
    }

    /**
     * @param canceled          기간 안 예약 시각의 취소 예약들
     * @param vehicleReservations 그 차량들의 예약 전부(상태 무관)
     * @param visitDates        차량 → 방문 날짜
     * @return 미재예약 차량 → 그 차량의 기준 취소 예약(가장 늦은 예약 시각), 기준 시각이 늦은 순
     */
    static Map<Long, ReservationStat> notRebooked(Collection<ReservationStat> canceled,
                                                         Collection<ReservationStat> vehicleReservations,
                                                         Map<Long, List<LocalDate>> visitDates) {
        Map<Long, ReservationStat> latestCanceled = new LinkedHashMap<>();
        for (ReservationStat r : canceled) {
            if (!r.canceled()) {
                continue;
            }
            latestCanceled.merge(r.vehicleId(), r, (a, b) -> a.reservedAt().isAfter(b.reservedAt()) ? a : b);
        }
        Map<Long, ReservationStat> result = new LinkedHashMap<>();
        latestCanceled.values().stream()
            .sorted(Comparator.comparing(ReservationStat::reservedAt).reversed().thenComparing(ReservationStat::reservationId))
            .forEach(base -> {
                boolean rebooked = vehicleReservations.stream().anyMatch(r -> r.vehicleId() == base.vehicleId()
                    && !r.canceled() && !r.reservedAt().isBefore(base.reservedAt()));
                boolean visited = visitDates.getOrDefault(base.vehicleId(), List.of()).stream()
                    .anyMatch(d -> !d.isBefore(base.reservedAt().toLocalDate()));
                if (!rebooked && !visited) {
                    result.put(base.vehicleId(), base);
                }
            });
        return result;
    }
}
