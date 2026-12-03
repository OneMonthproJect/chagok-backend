package com.wanted.chagok.domain.contact.api;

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
}
