package com.wanted.chagok.domain.shop.dto;

import java.time.LocalDateTime;

/**
 * API 68 {@code brnCheck} (P2-E1, 제안 기본값 4·사용자 결정 ❓2 (가)): 사업자등록번호를 바꿨을 때만 있다. {@code ACTIVE} = 국세청 계속사업자
 * (또는 시연 예외)로 확인, {@code UNCHECKED} = 조회 실패·키 없음으로 확인하지 못했지만 저장함({@code checkedAt} null).
 */
public record BrnCheck(String status, LocalDateTime checkedAt) {
    public static final String ACTIVE = "ACTIVE";
    public static final String UNCHECKED = "UNCHECKED";
}
