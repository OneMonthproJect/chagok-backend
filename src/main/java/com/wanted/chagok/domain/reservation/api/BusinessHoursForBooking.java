package com.wanted.chagok.domain.reservation.api;

import java.time.LocalDateTime;
import java.util.Optional;

/**
 * 예약 등록·변경(API 16·19)이 정비소 운영시간을 확인하는 창구 (P2-E1, chagok-docs#335 계약 2장). reservation 도메인은 shop을 직접 부르지
 * 않는다(CONVENTIONS 3장 의존 표, 사용자 결정 2026-12-04) — 구현은 두 도메인 api를 함께 쓰는 {@code screen}에 둔다({@link ContactForLink}와 같은 방식).
 */
public interface BusinessHoursForBooking {

    /**
     * 예약 일시가 운영시간에 걸리는 이유 — {@code OUTSIDE_HOURS}·{@code CLOSED_DAY}·{@code BREAK}·{@code CLOSURE}
     * (400 {@code OUTSIDE_BUSINESS_HOURS}의 {@code details.reason}). 운영시간 미설정이면 빈 값(제한 없음).
     */
    Optional<String> findConflict(long shopId, LocalDateTime at);

    /**
     * 운영시간 저장(70)·임시 휴무 추가(71)와 겹치지 않게 정비소 행을 공유 잠금한다(트랜잭션 끝까지). 잠금 순서는 차량 → 정비소 → 직원이다.
     * 잠근 뒤 {@link #findConflict}로 다시 보면 커밋된 최신 운영시간이다.
     */
    void lockForBooking(long shopId);
}
