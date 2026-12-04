package com.wanted.chagok.domain.reservation.api;

import java.util.Optional;

/**
 * 예약 등록(API 16)이 연결할 연락 기록을 확인하는 창구 (P2-E2 3단계). reservation 도메인은 contact를 직접 부르지 않는다(CONVENTIONS 3장)
 * — 구현은 두 도메인 api를 함께 쓰는 {@code screen}에 둔다.
 */
public interface ContactForLink {

    /**
     * 그 정비소의 연락 기록. 없거나 다른 정비소 기록이면 빈 값(격리).
     *
     * @return (고객 id, 결과 이름)
     */
    Optional<Linkable> find(long shopId, long contactLogId);

    /** 연결 판정 재료 — 메모·연락처는 싣지 않는다 */
    record Linkable(long customerId, String result) {
    }
}
