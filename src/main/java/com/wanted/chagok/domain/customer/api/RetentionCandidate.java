package com.wanted.chagok.domain.customer.api;

import java.time.LocalDate;
import java.util.List;

/**
 * 보관 기간(F-CUS-11, API 48·49) 판정 재료: 고객 한 명, 등록일, 차량 목록 (Entity가 아니라 값). 판정(마지막 방문일·5년)은 여러 도메인에
 * 걸치므로 {@code screen/lifecycle}이 한다(D-74). 여기에는 customer가 아는 값만 있다.
 *
 * <p>{@code registeredDate}는 고객 등록일(서울 날짜, 07 1장)이다. {@code vehicles}는 id 오름차순이고 차량이 없으면 빈 목록이다.
 * {@code phone}은 48 검색(P2-E5)에만 쓰는 저장된 전체 번호다 — 응답·로그에 싣지 않는다. 49 잠금 조회처럼 검색이 없으면 null이다.
 */
public record RetentionCandidate(
    long customerId,
    String name,
    String phone,
    LocalDate registeredDate,
    List<VehicleRef> vehicles
) {

    public RetentionCandidate(long customerId, String name, LocalDate registeredDate, List<VehicleRef> vehicles) {
        this(customerId, name, null, registeredDate, vehicles);
    }
}
