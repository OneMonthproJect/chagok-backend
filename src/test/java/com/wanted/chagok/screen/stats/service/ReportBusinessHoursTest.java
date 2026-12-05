package com.wanted.chagok.screen.stats.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.wanted.chagok.domain.reservation.api.ReservationStat;
import com.wanted.chagok.domain.shop.api.BusinessCalendar;
import com.wanted.chagok.domain.shop.api.BusinessHoursHistory;
import com.wanted.chagok.screen.stats.dto.ReportResponse;
import com.wanted.chagok.screen.stats.dto.ReportResponse.BusinessHours;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * API 58 영업시간 기준(E1 연동, chagok-backend#233): 그날 적용된 운영시간으로 영업일·예약 판정·요일 평균·연 시간을 센다. 재료(날짜별 운영시간)는
 * shop {@code api}가 주고(ShopHoursHistoryTest), 여기서는 산식만 본다. 문장은 {@link ReportNarrator}. DB 없음.
 */
class ReportBusinessHoursTest {

    // 2026-11-30(월) ~ 2026-12-06(일), 7일
    private static final LocalDate MON = LocalDate.of(2026, 11, 30);
    private static final LocalDate SUN = MON.plusDays(6);
    private static final BusinessCalendar.Day OPEN = new BusinessCalendar.Day(false, LocalTime.of(9, 0), LocalTime.of(18, 0),
        LocalTime.of(12, 0), LocalTime.of(13, 0));
    private static final BusinessCalendar.Day CLOSED = new BusinessCalendar.Day(true, null, null, null, null);

    /** 월~토 09~18 휴게 12~13, 일 휴무. {@code from}부터 안다 */
    private static BusinessHoursHistory history(LocalDate from, Set<LocalDate> closures) {
        Map<LocalDate, BusinessCalendar.Day> days = new HashMap<>();
        for (LocalDate d = from; !d.isAfter(SUN); d = d.plusDays(1)) {
            days.put(d, d.getDayOfWeek() == DayOfWeek.SUNDAY ? CLOSED : OPEN);
        }
        return new BusinessHoursHistory(from, days, closures);
    }

    private static ReservationStat live(long id, String at) {
        LocalDateTime time = LocalDateTime.parse(at);
        return new ReservationStat(id, id, time, "RESERVED", 7, time.minusDays(3), null);
    }

    @Test
    @DisplayName("미설정이면 configured=false, 7일 모두 모름, 예약은 전부 UNKNOWN, 요일 평균 null(7개는 그대로)")
    void notConfigured() {
        BusinessHours b = ReportBusinessHours.of(BusinessHoursHistory.NONE, List.of(live(1, "2026-11-30T10:00")), MON, SUN);
        assertThat(b.configured()).isFalse();
        assertThat(b.effectiveFrom()).isNull();
        assertThat(b.knownDays()).isZero();
        assertThat(b.unknownDays()).isEqualTo(7);
        assertThat(b.reservationsBySlot()).containsExactly(Map.entry("IN_HOURS", 0L), Map.entry("BREAK", 0L), Map.entry("OUTSIDE_HOURS", 0L),
            Map.entry("CLOSED_DAY", 0L), Map.entry("CLOSURE", 0L), Map.entry("UNKNOWN", 1L));
        assertThat(b.byWeekday()).hasSize(7).allSatisfy(w -> assertThat(w.average()).isNull());
        assertThat(b.openHours()).isEmpty();
    }

    @Test
    @DisplayName("영업일·정기 휴무·임시 휴무를 나누고, 예약을 그날 운영시간으로 6가지로 판정한다(합 = 취소 제외 예약 수)")
    void classify() {
        LocalDate wed = MON.plusDays(2);
        BusinessHours b = ReportBusinessHours.of(history(MON, Set.of(wed)), List.of(
            live(1, "2026-11-30T09:00"),  // 월 영업 안
            live(2, "2026-11-30T12:30"),  // 월 휴게
            live(3, "2026-11-30T18:00"),  // 월 닫는 시각 = 밖
            live(4, "2026-12-02T10:00"),  // 수 임시 휴무
            live(5, "2026-12-06T10:00"),  // 일 정기 휴무
            live(6, "2026-12-01T17:30")), // 화 영업 안(마지막 칸)
            MON, SUN);
        assertThat(b.configured()).isTrue();
        assertThat(b.knownDays()).isEqualTo(7);
        assertThat(b.openDays()).isEqualTo(5);         // 월·화·목·금·토
        assertThat(b.regularClosedDays()).isEqualTo(1); // 일
        assertThat(b.closureDays()).isEqualTo(1);       // 수
        assertThat(b.reservationsBySlot()).containsExactly(Map.entry("IN_HOURS", 2L), Map.entry("BREAK", 1L), Map.entry("OUTSIDE_HOURS", 1L),
            Map.entry("CLOSED_DAY", 1L), Map.entry("CLOSURE", 1L), Map.entry("UNKNOWN", 0L));
        // 요일 평균은 영업일만: 월 3건 / 1일(시각 무관 — 영업시간 밖·휴게도 그날 예약), 수·일은 영업일 0 → null
        ReportResponse.BusinessWeekday monday = b.byWeekday().get(0);
        assertThat(monday.openDays()).isEqualTo(1);
        assertThat(monday.count()).isEqualTo(3);
        assertThat(monday.average()).isEqualTo(3.0);
        assertThat(b.byWeekday().get(2).average()).isNull();
        assertThat(b.byWeekday().get(6).average()).isNull();
    }

    @Test
    @DisplayName("연 시간: 정시·30분 칸 중 하나라도 영업이면 연 시(時) — 휴게 12시는 닫힘, 휴무 요일은 칸 없음")
    void openHours() {
        BusinessHours b = ReportBusinessHours.of(history(MON, Set.of()), List.of(), MON, SUN);
        List<Integer> mondayHours = b.openHours().stream().filter(h -> h.weekday().equals("MONDAY")).map(ReportResponse.OpenHour::hour).toList();
        assertThat(mondayHours).containsExactly(9, 10, 11, 13, 14, 15, 16, 17);
        assertThat(b.openHours()).noneMatch(h -> h.weekday().equals("SUNDAY"));
        assertThat(b.openHours()).allSatisfy(h -> assertThat(h.openDays()).isEqualTo(1));
    }

    @Test
    @DisplayName("저장 전 날짜는 「모름」 — 영업일·요일 평균에서 빼고 예약은 UNKNOWN(지난 날짜를 지금 운영시간으로 판정하지 않음)")
    void unknownBeforeEffectiveFrom() {
        LocalDate thu = MON.plusDays(3);
        BusinessHours b = ReportBusinessHours.of(history(thu, Set.of()), List.of(live(1, "2026-11-30T10:00"), live(2, "2026-12-03T10:00")), MON, SUN);
        assertThat(b.effectiveFrom()).isEqualTo(thu);
        assertThat(b.knownDays()).isEqualTo(4);
        assertThat(b.unknownDays()).isEqualTo(3);
        assertThat(b.openDays()).isEqualTo(3); // 목·금·토
        assertThat(b.reservationsBySlot().get("UNKNOWN")).isEqualTo(1L);
        assertThat(b.reservationsBySlot().get("IN_HOURS")).isEqualTo(1L);
        assertThat(b.byWeekday().get(0).openDays()).isZero();
        assertThat(b.byWeekday().get(0).count()).isZero(); // 월 예약은 모르는 날이라 영업일 평균에 넣지 않음
    }
}
