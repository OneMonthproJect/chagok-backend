package com.wanted.chagok.domain.contact.dto;

/**
 * API 29 응답 (08 29번): 기록한 연락의 번호. 수정·삭제 API가 없어 이 번호로 할 수 있는 일은 없지만 08의 응답 모양이다.
 *
 * @param contactId 저장된 {@code contact_log}의 id
 */
public record ContactCreateResponse(long contactId) {
}
