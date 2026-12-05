package com.wanted.chagok.domain.shop.api;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Map;
import java.util.Optional;

/**
 * 운영시간이 설정된 정비소의 판정 재료 (P2-E1). 요일별 운영시간 7개와 임시 휴무 날짜(오늘 이후). 운영시간 충돌 안내(70·71)와
 * 예약 등록·변경 검사(16·19, 다음 PR)가 이 한 곳의 판정({@link #conflictAt})을 쓴다 — 같은 시각이면 같은 답이다.
 *
 * @param weekdays 요일 → 그날 운영시간 (7개 모두 있음)
 * @param closures 임시 휴무 날짜 → 사유(없으면 null)
 */
public record BusinessCalendar(Map<DayOfWeek, Day> weekdays, Map<LocalDate, String> closures) {

    /** 하루 운영시간. 휴무면 시각이 모두 null, 휴게 없음이면 휴게 두 칸이 null. */
    public record Day(boolean closed, LocalTime openTime, LocalTime closeTime, LocalTime breakStart, LocalTime breakEnd) {
    }

    /**
     * 그 시각에 시작하는 예약(30분 칸)이 운영시간에 걸리는 이유. 걸리지 않으면 빈 값.
     * 영업시간 밖 = 시작 시각 &lt; 여는 시각 또는 시작 시각 ≥ 닫는 시각, 휴게 = 휴게 시작 ≤ 시작 시각 &lt; 휴게 종료.
     */
    public Optional<HoursConflictReason> conflictAt(LocalDateTime at) {
        return judge(closures.containsKey(at.toLocalDate()), weekdays.get(at.getDayOfWeek()), at.toLocalTime());
    }

    /**
     * 판정 한 곳 — {@link #conflictAt}와 지난 날짜의 운영시간({@link BusinessHoursHistory}, API 58)이 함께 쓴다. 같은 운영시간·시각이면 같은 답이다.
     *
     * @param closure 그날이 임시 휴무인가
     * @param day     그날 요일의 운영시간(없으면 정기 휴무로 본다)
     */
    public static Optional<HoursConflictReason> judge(boolean closure, Day day, LocalTime time) {
        if (closure) {
            return Optional.of(HoursConflictReason.CLOSURE);
        }
        if (day == null || day.closed()) {
            return Optional.of(HoursConflictReason.CLOSED_DAY);
        }
        if (time.isBefore(day.openTime()) || !time.isBefore(day.closeTime())) {
            return Optional.of(HoursConflictReason.OUTSIDE_HOURS);
        }
        if (day.breakStart() != null && !time.isBefore(day.breakStart()) && time.isBefore(day.breakEnd())) {
            return Optional.of(HoursConflictReason.BREAK);
        }
        return Optional.empty();
    }
}
