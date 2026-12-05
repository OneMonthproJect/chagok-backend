package com.wanted.chagok.global.auth;

/**
 * 계정 상태를 읽는 계약 (08 0.6, 11 3.3.1, chagok-docs#207 (가), D-79). 구현은 {@code account} 도메인의 service다.
 * 이 인터페이스는 추상화가 목적이 아니라 의존 방향 때문에 있다 — {@code global}이 {@code domain}을 import하지 못하므로
 * {@code global/auth}가 계약을 정하고 {@code account}가 구현한다(CONVENTIONS 3장 규칙 표).
 *
 * <p>요청마다 한 번 불린다(캐시 없음). 구현은 읽기 전용 트랜잭션이어야 한다.
 */
public interface AccountStatusReader {

    /**
     * 토큰의 {@code staffId}로 계정 상태를 판정한다. 판정 순서는 {@link AccountStatus}의 순서이고 계정이 없으면
     * {@link AccountStatus#NOT_FOUND}다(예외를 던지지 않는다).
     */
    AccountStatus read(long staffId);
}
