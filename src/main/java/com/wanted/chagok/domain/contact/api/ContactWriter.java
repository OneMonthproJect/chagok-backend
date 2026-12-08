package com.wanted.chagok.domain.contact.api;

/**
 * contact가 다른 도메인에 주는 쓰기 계약. 읽기 계약 {@link ContactReader}와 나눠 둔다. 구현은 {@code ContactService}다.
 * 연락 기록은 수정·삭제하지 않는다(07 4.3). 예외는 하나뿐이다: 고객 익명화(API 49) 때 {@code memo}만 비운다(PM 답, chagok-backend#155).
 */
public interface ContactWriter {

    /**
     * 그 고객의 연락 기록 {@code memo}를 모두 비운다(null). 결과·연락일·기록한 계정은 그대로라 이력은 남는다. 호출한 쪽(익명화 49)의
     * 트랜잭션에 참여하므로 익명화가 실패하면 함께 취소된다. 다른 고객·다른 정비소의 기록은 건드리지 않는다.
     * 정비 기록·예약의 메모는 이 계약이 다루지 않는다(보존). 비운 기록 수를 돌려준다.
     * 주의: 이 호출은 그 트랜잭션의 영속성 컨텍스트를 비우므로(clearAutomatically) 트랜잭션의 <b>마지막</b>에 불러야 한다.
     * 먼저 읽어 둔 엔티티는 이후 분리 상태가 된다.
     */
    int clearMemosForAnonymization(long shopId, long customerId);
}
