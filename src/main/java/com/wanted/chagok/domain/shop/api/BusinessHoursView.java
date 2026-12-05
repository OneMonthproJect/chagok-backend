package com.wanted.chagok.domain.shop.api;

import java.time.LocalDate;
import java.util.List;

/**
 * API 69 응답·70 응답의 운영시간 부분 (P2-E1 계약 1장 {@code BusinessHours}). 70 응답은 이 값에 충돌 예약을 붙인다({@code screen}).
 *
 * @param configured    7개 요일이 저장되어 있는가. 아니면 {@code weekdays}는 빈 목록
 * @param weekdays      월요일부터 일요일까지 7개(설정 시)
 * @param closures      오늘 이후 임시 휴무, 날짜순
 * @param version       운영시간 version(70 요청에 그대로 보낸다)
 * @param effectiveFrom 운영시간을 처음 저장한 날. 미설정이면 null
 */
public record BusinessHoursView(boolean configured, List<WeekdayHoursView> weekdays, List<ClosureView> closures, int version,
                                LocalDate effectiveFrom) {
}
