package com.wanted.chagok.domain.shop.api;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 기간의 날짜별 운영시간 (API 58 영업시간 기준, chagok-backend#233). 지금 운영시간이 아니라 <b>그날 적용된</b> 운영시간이다 — 운영시간을 바꿔도
 * 지난 날짜의 판정이 바뀌지 않게(통계 왜곡 방지) 변경 이력에서 되살린다. 판정은 {@link BusinessCalendar#judge} 한 곳이다.
 * <ul>
 *   <li>운영시간을 처음 저장한 날({@code effectiveFrom}) 전 날짜는 「모름」이다 — 그때 운영시간을 지어내지 않는다.</li>
 *   <li>그날 운영시간 = 그날(포함)까지 마지막으로 저장한 값. 같은 날 여러 번 바꾸면 그날 마지막 값이다(저장한 날부터 적용, 69 {@code effectiveFrom}과 같은 기준).</li>
 *   <li>임시 휴무는 지난 날짜를 지울 수 없어(71 삭제는 오늘 이후만) 표에 남은 날짜가 그대로 이력이다.</li>
 * </ul>
 *
 * @param effectiveFrom 운영시간을 처음 저장한 날. 미설정이면 null(그러면 모든 날짜가 「모름」)
 * @param days          운영시간을 아는 날짜 → 그날 요일의 운영시간
 * @param closures      기간 안 임시 휴무 날짜
 */
public record BusinessHoursHistory(LocalDate effectiveFrom, Map<LocalDate, BusinessCalendar.Day> days, Set<LocalDate> closures) {

    public static final BusinessHoursHistory NONE = new BusinessHoursHistory(null, Map.of(), Set.of());

    public boolean known(LocalDate date) {
        return days.containsKey(date);
    }

    /** 그날이 영업일인가(아는 날이고 정기 휴무 요일·임시 휴무가 아님) */
    public boolean open(LocalDate date) {
        BusinessCalendar.Day day = days.get(date);
        return day != null && !day.closed() && !closures.contains(date);
    }

    /** 그 시각에 시작하는 예약이 그날 운영시간에 걸리는 이유(걸리지 않으면 빈 값). 모르는 날은 먼저 {@link #known}으로 거른다. */
    public Optional<HoursConflictReason> conflictAt(LocalDateTime at) {
        LocalDate date = at.toLocalDate();
        if (!known(date)) {
            throw new IllegalArgumentException("운영시간을 모르는 날짜: " + date);
        }
        return BusinessCalendar.judge(closures.contains(date), days.get(date), at.toLocalTime());
    }
}
