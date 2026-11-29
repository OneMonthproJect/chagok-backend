package com.wanted.chagok.screen.stats.dto;

/**
 * API 30 응답 (08 8.2).
 *
 * @param newCustomers       등록일(서울 날짜)이 기간 안인 고객 수
 * @param returningCustomers 기간 안에 방문이 있고 {@code from} 이전에도 방문이 있는 고객 수 (04 F-STAT-01)
 */
public record CustomerStatsResponse(long newCustomers, long returningCustomers) {
}
