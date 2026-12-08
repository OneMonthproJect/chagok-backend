package com.wanted.chagok.domain.reservation.service;

import com.wanted.chagok.domain.reservation.api.CancellationSummary;
import com.wanted.chagok.domain.reservation.api.ReservationStat;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 취소 시각(㉑ {@code canceled_at}) 기준 취소 집계 한 곳 (chagok-backend#224, 계약 chagok-docs#317 issuecomment-7371208653).
 * <ul>
 *   <li>취소 시각이 없는(V5 전·시연 시드) 취소는 {@code withoutTime}으로만 세고 두 지표에서 뺀다</li>
 *   <li>14일 안 재예약: 같은 차량에 <b>등록 시각 ≥ 취소 시각</b>이고 등록 날짜 ≤ 취소 날짜 + 14일인, 취소·노쇼가 아닌 예약이 있으면 1건.
 *       취소 전에 이미 잡아 둔 예약은 「재예약」이 아니다(등록 시각으로 가른다)</li>
 *   <li>취소 시점: 예약 날짜 − 취소 날짜(날짜 차이) — 0 이하 {@code SAME_DAY}(당일·지난 뒤), 1~2 {@code D1_2}, 3~7 {@code D3_7}, 8 이상 {@code D8_PLUS}</li>
 * </ul>
 * 「취소 후 미재예약」(57·58 {@link CanceledFollowUp})은 등록 시각 기준 그대로이고 이 클래스와 섞지 않는다.
 * 차량 예약은 호출하는 쪽({@link ReservationService})이 한 번에 읽어 넘긴다.
 */
final class CancellationStats {

    static final int REBOOK_DAYS = 14;
    static final List<String> LEAD_TIME_KEYS = List.of("SAME_DAY", "D1_2", "D3_7", "D8_PLUS");

    private CancellationStats() {
    }

    /**
     * @param canceled            기간 안 예약 시각의 예약들(취소가 아닌 줄은 무시)
     * @param vehicleReservations 그 차량들의 예약 전부(상태 무관)
     */
    static CancellationSummary summarize(Collection<ReservationStat> canceled, Collection<ReservationStat> vehicleReservations) {
        Map<Long, List<ReservationStat>> byVehicle = vehicleReservations.stream()
            .filter(r -> !r.canceled() && !r.noShow())
            .collect(Collectors.groupingBy(ReservationStat::vehicleId));
        Map<String, Long> leadTime = new LinkedHashMap<>();
        LEAD_TIME_KEYS.forEach(k -> leadTime.put(k, 0L));
        long withTime = 0;
        long withoutTime = 0;
        long rebooked = 0;
        for (ReservationStat c : canceled) {
            if (!c.canceled()) {
                continue;
            }
            LocalDateTime at = c.canceledAt();
            if (at == null) {
                withoutTime++;
                continue;
            }
            withTime++;
            if (rebookedWithin(at, byVehicle.getOrDefault(c.vehicleId(), List.of()))) {
                rebooked++;
            }
            leadTime.merge(leadTimeKey(ChronoUnit.DAYS.between(at.toLocalDate(), c.reservedAt().toLocalDate())), 1L, Long::sum);
        }
        return new CancellationSummary(withTime, withoutTime, rebooked, leadTime);
    }

    private static boolean rebookedWithin(LocalDateTime canceledAt, List<ReservationStat> live) {
        var lastDay = canceledAt.toLocalDate().plusDays(REBOOK_DAYS);
        return live.stream().anyMatch(r -> !r.createdAt().isBefore(canceledAt) && !r.createdAt().toLocalDate().isAfter(lastDay));
    }

    static String leadTimeKey(long days) {
        if (days <= 0) {
            return "SAME_DAY";
        }
        if (days <= 2) {
            return "D1_2";
        }
        return days <= 7 ? "D3_7" : "D8_PLUS";
    }
}
