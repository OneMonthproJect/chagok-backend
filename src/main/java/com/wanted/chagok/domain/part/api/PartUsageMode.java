package com.wanted.chagok.domain.part.api;

/**
 * 사용 목록을 바꾸는 계기. 현재고가 바뀔 때 남기는 이동 유형이 달라진다(chagok-docs#335 계약 2장 Movement 표).
 */
public enum PartUsageMode {
    /** 12 정비 저장: 새 방문의 첫 사용 목록 — 쓴 만큼 {@code MAINTENANCE_OUT} */
    VISIT_SAVE,
    /** 84 사용 부품 전체 교체: 이전 목록과의 차이만 {@code MAINTENANCE_CORRECTION} */
    VISIT_EDIT
}
