package com.wanted.chagok.domain.contact.api;

/**
 * 예약과 이을 연락 기록 한 건 (P2-E2 3단계, API 16 {@code contactLogId}). 메모는 싣지 않는다.
 *
 * @param id         연락 기록 id
 * @param customerId 연락한 고객
 * @param result     연락 결과 이름(08 0.4)
 */
public record ContactLink(long id, long customerId, String result) {
}
