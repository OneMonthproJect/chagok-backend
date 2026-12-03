package com.wanted.chagok.domain.contact.api;

import java.time.LocalDateTime;

/**
 * 운영 집계용 연락 기록 한 줄 (P1-보완 04, API 57·58). 메모는 싣지 않는다(개인정보 최소, POL-46).
 *
 * @param result 연락 결과 이름(08 0.4: RESERVED·ABSENT·ALREADY_DONE·CONTACTED·WRONG_NUMBER·REFUSED)
 */
public record ContactRef(long customerId, String result, LocalDateTime contactedAt) {
}
