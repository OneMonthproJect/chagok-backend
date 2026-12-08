package com.wanted.chagok.domain.maintenance.api;

/**
 * 운영 분석(P1-보완 04, API 58 {@code byItem}): 기간 안 기록일의 정비 기록을 항목·구분별로 센 수. 방문 수가 아니라 기록 행 수다.
 *
 * @param type 구분 이름(08 0.4: REPLACE·INSPECT·EXTERNAL·DECLINE)
 */
public record RecordCount(long itemId, String type, long count) {
}
