package com.wanted.chagok.domain.contact.api;

import java.util.Optional;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * contact가 다른 도메인에 주는 읽기 계약. {@code screen/target}이 API 14 대상 목록의 "연락함(날짜)" 꼬리표 값
 * ({@code contactedAt})을 조립할 때 쓴다 (chagok-docs#263 결정 (a), 04 F-CON-02, 07 4.3).
 * 구현은 {@code ContactService}다.
 */
public interface ContactReader {

    /**
     * 고객들의 "최근 연락일"을 한 번에 조회한다(건별 호출 금지, N+1 방지). 그 고객의 연락 기록 가운데 <b>30일 이내</b>인
     * 가장 최근 기록의 날짜다(D-59): 기록한 날 D부터 D+29일까지 값이 있고 D+30일부터 없다(08 14 {@code contactedAt}).
     * 30일 판정은 이 메서드 한 곳이 한다. 결과(성공·부재·번호 오류 등)는
     * 가리지 않는다. 기록이 없거나 30일이 지난 고객, 다른 정비소 고객은 결과에 없다(오류 아님). 입력이 비어 있으면 빈 Map.
     *
     * @return customerId → 최근 연락 기록의 날짜
     */
    Map<Long, LocalDate> findRecentContactDates(long shopId, Collection<Long> customerIds);

    /** 그 고객의 연락 기록이 기간과 결과에 관계없이 하나라도 있는지. 고객 삭제(API 45)의 "이력 있음" 판정에 쓴다(04 F-CUS-10 K11). */
    boolean existsAnyContact(long shopId, long customerId);

    /**
     * 운영 집계(P1-보완 04, API 57·58): 연락 시각이 {@code from} 이상 {@code toExclusive} 미만인 그 정비소 연락 기록 전부, 연락 시각 순.
     * 메모는 싣지 않는다. 기간 상한은 호출하는 쪽이 정한다.
     */
    List<ContactRef> findContactsInPeriod(long shopId, LocalDateTime from, LocalDateTime toExclusive);

    /** 그 정비소의 연락 기록 한 건(예약 연결 확인용, P2-E2 3단계). 없거나 다른 정비소 기록이면 빈 값. */
    Optional<ContactLink> findOwnedContact(long shopId, long contactLogId);

    /** 기간 안 결과가 「예약함」(RESERVED)인 그 정비소 연락 기록 id (P2-E2 3단계, API 58 {@code contactReservations}) */
    List<Long> findReservedContactIds(long shopId, LocalDateTime from, LocalDateTime toExclusive);

    /**
     * 「연락 후 미예약」의 연락 쪽 후보 한 곳 (P1-보완 04 — 57 {@code CONTACTED_NO_RESERVATION}과 58 제안 R3가 같은 판정을 쓴다,
     * chagok-docs#315 issuecomment-7368697732 ③). 오늘 포함 최근 30일(연락함 꼬리표 D-59와 같은 길이) 안 고객별 <b>가장 최근</b> 연락 기록 중
     * 결과가 부재({@code ABSENT})·연락함({@code CONTACTED})인 것만, 연락 시각이 늦은 순. 가장 최근 결과가 예약함·이미 정비함·번호 오류·연락 거부면
     * 다시 권할 대상이 아니라 빠진다. 「그 뒤 예약이 생겼는지」는 reservation({@code findKeysBookedSince})이 본다.
     */
    List<ContactRef> findRecentNoReservationCandidates(long shopId);
}
