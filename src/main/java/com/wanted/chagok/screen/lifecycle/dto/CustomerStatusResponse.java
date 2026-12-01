package com.wanted.chagok.screen.lifecycle.dto;

import com.wanted.chagok.domain.customer.api.CustomerStatus;

/** API 43·44 응답 (08 8.5): 바뀐 뒤의 고객 상태. */
public record CustomerStatusResponse(long customerId, CustomerStatus status) {
}
