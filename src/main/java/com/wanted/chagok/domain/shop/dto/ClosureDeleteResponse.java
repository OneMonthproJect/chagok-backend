package com.wanted.chagok.domain.shop.dto;

import java.time.LocalDate;

/** API 72 응답 {@code { date }} (P2-E1 계약 1장). */
public record ClosureDeleteResponse(LocalDate date) {
}
