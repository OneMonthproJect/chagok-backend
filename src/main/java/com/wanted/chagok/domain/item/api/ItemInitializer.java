package com.wanted.chagok.domain.item.api;

/**
 * item이 {@code screen/admin}에 주는 쓰기 계약: 새 정비소의 기본 기준표 생성 (API 32 정비소 개설, F-ADM-01, D-74, 07 3.6 「기본 기준표 (D-01)」).
 * 정비소·사장 계정·기본 기준표를 한 트랜잭션으로 만드는 일은 호출하는 쪽이 {@code shop.api}·{@code account.api}의 생성 메서드와 차례로 부른다.
 * 구현은 {@code ItemService}. 읽기 계약({@link ItemReader})은 바꾸지 않고 따로 둔다.
 */
public interface ItemInitializer {

    /**
     * 그 정비소에 기본 기준표 6행(엔진오일·에어클리너·에어컨필터·브레이크패드·타이어 상태 점검·배터리, 07 3.6의 코드·이름·개월·km·순서)을
     * 모두 쓰는({@code active}) 상태로 만든다. 호출한 쪽 트랜잭션에 합류하므로 뒤 단계가 실패하면 함께 사라진다.
     */
    void createDefaultItems(long shopId);
}
