package com.wanted.chagok.domain.shop.repository;

import java.time.DayOfWeek;
import java.time.LocalTime;

/**
 * 운영시간 한 행의 값만 읽은 것(영속성 컨텍스트가 관리하지 않음). 판정({@code BusinessCalendar})은 늘 이걸로 읽는다 — 엔티티로 읽으면 같은 트랜잭션에서
 * 먼저 올라온 엔티티가 다른 트랜잭션이 커밋한 새 값을 가려서, 19가 공유 잠금 뒤 다시 보아도 옛 운영시간으로 판정한다.
 */
public record HoursRow(DayOfWeek weekday, boolean closed, LocalTime openTime, LocalTime closeTime, LocalTime breakStart,
                       LocalTime breakEnd) {
}
