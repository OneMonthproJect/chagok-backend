package com.wanted.chagok.domain.shop.api;

import java.time.LocalDate;

/** 임시 휴무 하나 (P2-E1 계약 1장 {@code closures[]}). 사유가 없으면 null. */
public record ClosureView(LocalDate date, String reason) {
}
