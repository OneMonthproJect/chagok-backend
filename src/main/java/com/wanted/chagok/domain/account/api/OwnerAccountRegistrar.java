package com.wanted.chagok.domain.account.api;

/**
 * account가 {@code screen/admin}에 주는 쓰기 계약: 정비소 개설 때 사장 계정 발급 (API 32, F-ADM-01, D-74). 정비소·사장 계정·기본 기준표를
 * 한 트랜잭션으로 만드는 일은 호출하는 쪽이 {@code shop.api}·{@code item.api}의 생성 메서드와 차례로 부른다. 구현은 {@code AccountService}.
 */
public interface OwnerAccountRegistrar {

    /**
     * 그 정비소의 사장 계정을 만들고 {@code staffId}를 돌려준다. 역할은 {@code OWNER}, {@code password_change_required = true}, 활성이다.
     * 아이디가 이미 있으면(다른 정비소 포함, 전체에서 유일) 409 {@code CONFLICT}이고 아무것도 저장하지 않는다. 호출한 쪽 트랜잭션에 합류하므로
     * 이 예외로 정비소도 함께 만들어지지 않는다. 비밀번호는 여기서 BCrypt 해시로 바꾼다(원문은 저장·기록하지 않는다).
     * 아이디·이름·임시 비밀번호 형식은 호출하는 쪽이 이미 검증했다.
     */
    long registerOwner(long shopId, String loginId, String name, String temporaryPassword);
}
