package com.wanted.chagok.domain.shop.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * API 60 응답 (chagok-docs#317 02-2 E). {@code status} 6종: {@code ACTIVE}(계속사업자)·{@code SUSPENDED}(휴업)·{@code CLOSED}(폐업,
 * {@code closedDate}가 있으면 함께)·{@code NOT_REGISTERED}(국세청 미등록)·{@code UNAVAILABLE}(조회 실패)·{@code DEMO_EXCEPTION}(시연용
 * 예외, {@code demo} 프로필 화이트리스트). {@code checkedAt}은 서버가 확인한 서울 시각(08 시각 형식). 저장하지 않는다.
 */
public record BusinessStatusResponse(String brn, String status, LocalDate closedDate, LocalDateTime checkedAt) {

    public static final String DEMO_EXCEPTION = "DEMO_EXCEPTION";
}
