package com.wanted.chagok.domain.reservation.service;

import com.wanted.chagok.domain.reservation.api.ReservationStat;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * 「취소 후 미재예약」·「노쇼 후 미예약」 판정 한 곳 (P1-보완 04, 57 {@code CANCELED_NOT_REBOOKED}·58 {@code canceledNotRebooked}, chagok-docs#317;
 * P2-E2 57 {@code NO_SHOW_NOT_FOLLOWED}는 기준 예약만 노쇼로 바꿔 같은 판정, chagok-docs#335 issuecomment-7406155741 2장).
 * 기준은 그 차량에서 <b>가장 나중에 등록한 취소 예약</b>이다(PM 결정 chagok-docs#315 issuecomment-7368697732 ②). 그 예약을 <b>등록한 시각</b>
 * 이후(같은 시각 포함)에 등록된 취소·노쇼가 아닌 예약도, 그 취소 예약 날짜 이후 방문도 확인되지 않으면 미재예약이다.
 * 예전에는 취소 예약의 <b>예약 시각</b> 이후 예약만 재예약으로 쳐서, 취소 뒤 더 이른 시각으로 다시 잡은 차량이 미재예약으로 잡혔다(2차 통합 안정화 D2).
 * 노쇼 예약은 재예약으로 치지 않는다. 취소 처리 시각(㉑ {@code canceled_at})은 쓰지 않는다. 같은 정비 목적의 재예약인지는 판단하지 않는다.
 * 방문 날짜는 호출하는 쪽이 {@code maintenance.api findVisitDates}로 넘긴다(이 클래스는 다른 도메인을 모른다).
 * {@code api} 패키지에는 구현을 두지 않으므로(CONVENTIONS 2장) 서비스 패키지의 판정 한 곳이고, 다른 패키지는
 * {@link com.wanted.chagok.domain.reservation.api.ReservationReader#findCanceledNotRebooked}·
 * {@link com.wanted.chagok.domain.reservation.api.ReservationReader#findNoShowNotRebooked}로만 쓴다.
 */
final class CanceledFollowUp {

    private CanceledFollowUp() {
    }

    /**
     * @param canceled          기간 안 예약 시각의 취소 예약들
     * @param vehicleReservations 그 차량들의 예약 전부(상태 무관)
     * @param visitDates        차량 → 방문 날짜
     * @return 미재예약 차량 → 그 차량의 기준 취소 예약(가장 나중에 등록한 것), 기준 예약 시각이 늦은 순
     */
    static Map<Long, ReservationStat> notRebooked(Collection<ReservationStat> canceled,
                                                         Collection<ReservationStat> vehicleReservations,
                                                         Map<Long, List<LocalDate>> visitDates) {
        return notRebooked(ReservationStat::canceled, canceled, vehicleReservations, visitDates);
    }

    /**
     * 같은 판정을 기준 예약의 종류만 바꿔 쓴다(P2-E2 57 {@code NO_SHOW_NOT_FOLLOWED}는 노쇼 예약이 기준, chagok-docs#335 issuecomment-7406155741 2장).
     * 재예약·방문 판정은 위와 같다 — 기준 예약을 등록한 시각 이후(같은 시각 포함) 등록된 취소·노쇼 아닌 예약, 기준 예약 날짜 이후 방문.
     *
     * @param isBase     기준 예약인지(취소 = {@link ReservationStat#canceled}, 노쇼 = {@link ReservationStat#noShow})
     * @param candidates 기간 안 예약 시각의 예약들(기준이 아닌 것은 건너뛴다)
     */
    static Map<Long, ReservationStat> notRebooked(Predicate<ReservationStat> isBase,
                                                  Collection<ReservationStat> candidates,
                                                  Collection<ReservationStat> vehicleReservations,
                                                  Map<Long, List<LocalDate>> visitDates) {
        Comparator<ReservationStat> registered = Comparator.comparing(ReservationStat::createdAt)
            .thenComparing(ReservationStat::reservedAt).thenComparing(ReservationStat::reservationId);
        Map<Long, ReservationStat> latestBase = new LinkedHashMap<>();
        for (ReservationStat r : candidates) {
            if (!isBase.test(r)) {
                continue;
            }
            latestBase.merge(r.vehicleId(), r, (a, b) -> registered.compare(a, b) >= 0 ? a : b);
        }
        Map<Long, ReservationStat> result = new LinkedHashMap<>();
        latestBase.values().stream()
            .sorted(Comparator.comparing(ReservationStat::reservedAt).reversed().thenComparing(ReservationStat::reservationId))
            .forEach(base -> {
                boolean rebooked = vehicleReservations.stream().anyMatch(r -> r.vehicleId() == base.vehicleId()
                    && !r.canceled() && !r.noShow() && !r.createdAt().isBefore(base.createdAt()));
                boolean visited = visitDates.getOrDefault(base.vehicleId(), List.of()).stream()
                    .anyMatch(d -> !d.isBefore(base.reservedAt().toLocalDate()));
                if (!rebooked && !visited) {
                    result.put(base.vehicleId(), base);
                }
            });
        return result;
    }
}
