package com.wanted.chagok.screen.stats.service;

import com.wanted.chagok.domain.reservation.api.ReservationStat;
import com.wanted.chagok.domain.shop.api.BusinessHoursHistory;
import com.wanted.chagok.domain.shop.api.HoursConflictReason;
import com.wanted.chagok.screen.stats.dto.ReportResponse;
import com.wanted.chagok.screen.stats.dto.ReportResponse.BusinessHours;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * API 58 영업시간 기준 (E1 연동, chagok-backend#233) — {@link BusinessHours}의 산식. 재료는 shop {@code api}의 날짜별 그날 운영시간
 * ({@link BusinessHoursHistory})이고, 판정은 16·19와 같은 한 곳({@code BusinessCalendar.judge})이다. 저장 없음, 기존 칸은 건드리지 않는다.
 */
final class ReportBusinessHours {

    private ReportBusinessHours() {
    }

    /**
     * @param live 기간 안 예약 시각인 예약 중 취소 아닌 것({@code byWeekday[].count}와 같은 집합)
     */
    static BusinessHours of(BusinessHoursHistory history, List<ReservationStat> live, LocalDate start, LocalDate end) {
        int days = 0;
        int known = 0;
        int open = 0;
        int regularClosed = 0;
        int closures = 0;
        Map<DayOfWeek, Integer> openByWeekday = new EnumMap<>(DayOfWeek.class);
        // 요일×시 → 그 시(時)에 영업한 날 수. 정시·30분 칸 중 하나라도 영업(판정 없음)이면 연 시간이다
        Map<Integer, Integer> openHours = new TreeMap<>();
        for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
            days++;
            if (!history.known(d)) {
                continue;
            }
            known++;
            if (history.closures().contains(d)) {
                closures++;
            } else if (!history.open(d)) {
                regularClosed++;
            } else {
                open++;
                openByWeekday.merge(d.getDayOfWeek(), 1, Integer::sum);
                for (int hour = 0; hour < 24; hour++) {
                    if (history.conflictAt(d.atTime(hour, 0)).isEmpty() || history.conflictAt(d.atTime(hour, 30)).isEmpty()) {
                        openHours.merge(d.getDayOfWeek().getValue() * 100 + hour, 1, Integer::sum);
                    }
                }
            }
        }

        Map<String, Long> slots = BusinessHours.zeroSlots();
        Map<DayOfWeek, Long> countByWeekday = new EnumMap<>(DayOfWeek.class);
        for (ReservationStat r : live) {
            LocalDate date = r.reservedAt().toLocalDate();
            if (!history.known(date)) {
                slots.merge("UNKNOWN", 1L, Long::sum);
                continue;
            }
            String slot = history.conflictAt(r.reservedAt()).map(HoursConflictReason::name).orElse("IN_HOURS");
            slots.merge(slot, 1L, Long::sum);
            if (history.open(date)) {
                countByWeekday.merge(date.getDayOfWeek(), 1L, Long::sum);
            }
        }

        List<ReportResponse.BusinessWeekday> byWeekday = new ArrayList<>();
        for (DayOfWeek day : DayOfWeek.values()) {
            int openDays = openByWeekday.getOrDefault(day, 0);
            long count = countByWeekday.getOrDefault(day, 0L);
            byWeekday.add(new ReportResponse.BusinessWeekday(day.name(), openDays, count,
                openDays == 0 ? null : Math.round((double) count / openDays * 100) / 100.0));
        }
        List<ReportResponse.OpenHour> hours = openHours.entrySet().stream()
            .map(e -> new ReportResponse.OpenHour(DayOfWeek.of(e.getKey() / 100).name(), e.getKey() % 100, e.getValue()))
            .toList();
        return new BusinessHours(history.effectiveFrom() != null, history.effectiveFrom(), known, days - known, open, regularClosed, closures,
            slots, byWeekday, hours);
    }
}
