package com.wanted.chagok.domain.account.dto;

import java.time.LocalDateTime;

/**
 * API 52 응답 (08 8.1 52): 동의 기록. 같은 정비소가 같은 버전에 이미 동의했으면 새로 만들지 않고 기존 기록을 그대로 준다.
 *
 * @param acceptedAt 동의한 시각(서버 {@code Clock}, Asia/Seoul)
 */
public record TermsAgreementResponse(long shopId, String termsVersion, LocalDateTime acceptedAt) {
}
