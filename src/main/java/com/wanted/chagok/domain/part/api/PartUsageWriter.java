package com.wanted.chagok.domain.part.api;

import java.util.List;

/**
 * part가 maintenance에 주는 쓰기 계약: 한 방문의 사용 부품을 정하고 {@code STOCK} 사용분만큼 재고를 맞춘다
 * (API 12 {@code parts}·84, chagok-docs#335 계약 3장). 구현은 {@code PartUsageService}다.
 *
 * <p>호출한 쪽의 쓰기 트랜잭션에 참여한다 — 하나라도 실패(재고 부족 409 등)하면 정비 기록 저장까지 함께 취소된다(부분 저장 없음).
 * 방문·차량 소유·권한(3일 규칙)·익명화 차량 409는 호출한 쪽(maintenance)이 먼저 확인했다는 전제다.
 * {@link PartUsageMode#VISIT_EDIT}는 호출한 쪽이 그 방문의 기록 행을 잠근 뒤에, 트랜잭션의 첫 일반 읽기로 지금 사용 목록을 읽게 부른다
 * (같은 방문의 동시 84가 순서대로 반영되려면 스냅샷이 잠금 이후여야 한다).
 */
public interface PartUsageWriter {

    /**
     * 부품을 읽지 않고 볼 수 있는 형식만 확인한다(출처 값·수량 형식·같은 {@code partId} 중복, 틀린 칸은 모아서 400).
     * {@link #replaceUsage}의 첫 검사와 같다. 84는 차량·방문 404·권한 403보다 먼저 부른다(계약 4장·08 0.1 「400 형식 → 404 소유」).
     * DB를 읽지 않으므로 잠금 순서(차량 → 방문 행 → 부품 행)에 영향이 없다.
     */
    void requireUsageFormat(List<PartUsageInput> usages);

    /**
     * 그 방문의 사용 부품 <b>전체를</b> {@code usages}로 바꾼다. 이전 목록과 비교해 {@code STOCK} 수량 차이만 재고 이동으로 남기므로
     * 같은 요청을 두 번 보내도 두 번째는 차이가 0이라 중복 차감이 없다. 빈 목록이면 사용 부품을 모두 지우고 {@code STOCK}분을 되돌린다.
     *
     * <p>확인 순서: 400 형식(출처 값·수량 형식·같은 {@code partId} 중복, 틀린 칸은 모아서) → 404 소유(다른 정비소·없는 {@code partId})
     * → 400 수량의 단위 검사(EA는 정수) → 400 사용 안 함 부품(새 줄이거나 수량·출처가 바뀐 줄, 그대로·삭제는 통과) →
     * 409 {@code INSUFFICIENT_STOCK}({@code details}: partId·available). 여러 부품 행은 {@code partId} 오름차순으로 잠가 교착을 막는다.
     *
     * @param staffId 재고 이동을 기록한 계정(토큰의 계정)
     * @return 바뀐 뒤의 사용 목록, {@code partId} 오름차순
     */
    List<PartUsageRef> replaceUsage(long shopId, long staffId, long vehicleId, String visitKey, List<PartUsageInput> usages,
                                    PartUsageMode mode);
}
