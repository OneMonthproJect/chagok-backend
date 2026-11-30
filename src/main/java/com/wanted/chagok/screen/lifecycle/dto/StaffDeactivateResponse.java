package com.wanted.chagok.screen.lifecycle.dto;

/**
 * API 50 응답 (08 50, 제안 초안 chagok-docs#216 코멘트): 비활성화된 계정의 id와 상태. 화면(S-09)은 성공하면 25 목록을 다시 읽는다.
 *
 * @param active 항상 {@code false}
 */
public record StaffDeactivateResponse(long staffId, boolean active) {
}
