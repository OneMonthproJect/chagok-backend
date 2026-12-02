package com.wanted.chagok.domain.shop.api;

/**
 * shop이 {@code screen/admin}에 주는 쓰기 계약: 정비소 개설 (API 32, F-ADM-01, D-74). 정비소·사장 계정·기본 기준표를 한 트랜잭션으로 만드는 일은
 * 세 도메인에 걸쳐 있어 호출하는 쪽({@code screen/admin})이 이 계약과 {@code account.api}·{@code item.api}의 생성 메서드를 차례로 부른다.
 * 구현은 {@code ShopService}. 읽기 계약({@link ShopReader})은 바꾸지 않고 따로 둔다.
 */
public interface ShopRegistrar {

    /**
     * 이용 중({@code ACTIVE}) 정비소를 만들고 id를 돌려준다. 호출한 쪽 트랜잭션에 합류한다 — 뒤 단계(사장 아이디 중복 409 등)가 실패하면
     * 정비소도 만들어지지 않는다. 사업자등록번호는 하이픈을 뺀 숫자로 저장한다(08 8.1 32). 형식 검증은 호출하는 쪽이 이미 했다.
     *
     * @param createdByAdminId 개설한 서비스 관리자(토큰의 {@code adminId})
     */
    long register(String name, String phone, String brn, String shopAddress, long createdByAdminId);
}
