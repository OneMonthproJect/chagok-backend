package com.wanted.chagok.domain.shop;

import static org.assertj.core.api.Assertions.assertThat;

import com.wanted.chagok.domain.shop.api.BusinessCalendar;
import com.wanted.chagok.domain.shop.api.BusinessCalendar.Day;
import com.wanted.chagok.domain.shop.api.HoursConflictReason;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 운영시간 판정 한 곳 (P2-E1 70·71 충돌 안내, 다음 PR의 16·19 검사). 경계는 30분 칸의 시작 시각 기준. DB 없음. */
class BusinessCalendarTest {

    // 2026-12-07 월요일, 2026-12-13 일요일
    private static final LocalDate MONDAY = LocalDate.of(2026, 12, 7);
    private static final LocalDate TUESDAY = MONDAY.plusDays(1);
    private static final LocalDate SUNDAY = MONDAY.plusDays(6);

    private static BusinessCalendar calendar(Map<LocalDate, String> closures) {
        Map<DayOfWeek, Day> days = new EnumMap<>(DayOfWeek.class);
        for (DayOfWeek d : DayOfWeek.values()) {
            days.put(d, new Day(false, LocalTime.of(9, 0), LocalTime.of(18, 0), LocalTime.of(12, 0), LocalTime.of(13, 0)));
        }
        days.put(DayOfWeek.TUESDAY, new Day(false, LocalTime.of(9, 0), LocalTime.of(18, 0), null, null));
        days.put(DayOfWeek.SUNDAY, new Day(true, null, null, null, null));
        return new BusinessCalendar(days, closures);
    }

    private static Optional<HoursConflictReason> at(BusinessCalendar calendar, LocalDate date, int hour, int minute) {
        return calendar.conflictAt(LocalDateTime.of(date, LocalTime.of(hour, minute)));
    }

    @Test
    @DisplayName("영업시간 경계: 여는 시각 09:00 통과, 08:30 밖, 닫는 시각 18:00 밖(마지막 칸 17:30 통과)")
    void openingBoundaries() {
        BusinessCalendar c = calendar(Map.of());
        assertThat(at(c, MONDAY, 9, 0)).isEmpty();
        assertThat(at(c, MONDAY, 8, 30)).contains(HoursConflictReason.OUTSIDE_HOURS);
        assertThat(at(c, MONDAY, 17, 30)).isEmpty();
        assertThat(at(c, MONDAY, 18, 0)).contains(HoursConflictReason.OUTSIDE_HOURS);
    }

    @Test
    @DisplayName("휴게: 12:00·12:30은 BREAK, 13:00은 통과, 휴게 없는 요일은 12:00 통과")
    void breakBoundaries() {
        BusinessCalendar c = calendar(Map.of());
        assertThat(at(c, MONDAY, 12, 0)).contains(HoursConflictReason.BREAK);
        assertThat(at(c, MONDAY, 12, 30)).contains(HoursConflictReason.BREAK);
        assertThat(at(c, MONDAY, 13, 0)).isEmpty();
        assertThat(at(c, TUESDAY, 12, 0)).isEmpty();
    }

    @Test
    @DisplayName("정기 휴무 요일은 CLOSED_DAY, 임시 휴무는 요일 판정보다 먼저 CLOSURE")
    void closedDayAndClosure() {
        BusinessCalendar c = calendar(Map.of(MONDAY, "설비 점검"));
        assertThat(at(c, SUNDAY, 10, 0)).contains(HoursConflictReason.CLOSED_DAY);
        assertThat(at(c, MONDAY, 10, 0)).contains(HoursConflictReason.CLOSURE);
        assertThat(at(c, MONDAY, 8, 0)).contains(HoursConflictReason.CLOSURE);
        assertThat(at(c, TUESDAY, 10, 0)).isEmpty();
    }
}
