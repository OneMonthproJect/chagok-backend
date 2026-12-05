package com.wanted.chagok.domain.shop.api;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Optional;

/**
 * 다른 도메인이 정비소를 읽는 유일한 통로 (CONVENTIONS 1장 1번). {@code account}가 로그인·내 계정 응답의 정비소명을 얻는 데 쓴다
 * (CONVENTIONS 3장: account → shop.api).
 */
public interface ShopReader {

    /** 정비소가 없으면 빈 값. 정비소 소속 확인(격리)이 아니라 이미 확정된 {@code shopId}의 표시값 조회다. */
    Optional<ShopRef> findById(long shopId);

    /**
     * 운영시간 판정 재료 (P2-E1). 운영시간이 미설정(요일 행 없음)이면 빈 값이고, 그러면 예약 시각을 제한하지 않는다(계약 2장).
     * 임시 휴무는 오늘(서울) 이후만 담는다.
     */
    Optional<BusinessCalendar> findCalendar(long shopId);

    /**
     * 기간(양 끝 포함)의 날짜별 그날 적용된 운영시간 (API 58 영업시간 기준, chagok-backend#233). 지금 운영시간으로 지난 날짜를 판정하지 않는다 —
     * 규칙은 {@link BusinessHoursHistory}. 운영시간 미설정이면 모든 날짜가 「모름」. 읽기만 하고 잠그지 않는다.
     */
    BusinessHoursHistory findHoursHistory(long shopId, LocalDate from, LocalDate to);

    /**
     * 예약 일시가 운영시간에 걸리는 이유 (P2-E1 16·19, screen이 예약 쪽 창구로 잇는다). 운영시간 미설정이면 빈 값(제한 없음). 판정은 {@link BusinessCalendar#conflictAt} 한 곳이다.
     * 호출한 쪽 트랜잭션의 일반 조회라 다른 저장을 잠그지 않고, 운영시간은 관리 엔티티가 아니라 값으로 읽어 늘 커밋된 값이다.
     */
    Optional<HoursConflictReason> findHoursConflict(long shopId, LocalDateTime at);

    /**
     * 예약 등록·변경이 운영시간 저장(70)·임시 휴무 추가(71)와 겹치지 않게 정비소 행을 공유 잠금한다(트랜잭션 끝까지). 70·71은 같은 행을 배타 잠금하므로,
     * 잠근 뒤 {@link #findHoursConflict}로 다시 보면 커밋된 최신 운영시간이고, 반대로 70·71이 기다렸다가 읽는 걸린 예약에는 이 예약이 들어 있다.
     * 잠금 순서는 차량 → 정비소 → 직원이다(호출하는 쪽이 지킨다).
     */
    void lockHoursForBooking(long shopId);
}
