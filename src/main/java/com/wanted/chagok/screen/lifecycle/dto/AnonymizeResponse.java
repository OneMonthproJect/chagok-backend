package com.wanted.chagok.screen.lifecycle.dto;

import java.time.LocalDateTime;

/** API 49 응답 (08 8.4). {@code anonymizedAt}은 07 {@code customer.anonymized_at}과 같은 값이다. */
public record AnonymizeResponse(long customerId, LocalDateTime anonymizedAt) {
}
