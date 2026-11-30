package com.wanted.chagok.domain.account.dto;

import com.wanted.chagok.global.auth.StaffRole;

/**
 * API 03 응답 (08 03). API 01 응답의 {@code staff}도 같은 모양이다. 프론트 {@code types.ts}·{@code mocks}가 이 모양을 따른다.
 *
 * <p>P1 계정 상태 필드(08 03, 0.6): {@code passwordChangeRequired}가 true면 24 단계, {@code termsAgreementRequired}가 true면(사장이고 그 정비소에
 * 현재 약관 버전 동의 기록이 없음, 정비사는 항상 false) 52 단계다. {@code termsVersion}은 동의가 필요할 때만 값이 있고 아니면 null이다.
 * 화면 라우팅은 이 값으로 같은 단계를 보여 줄 뿐이고, 단계를 건너뛰어도 서버가 막는다(X19~X21).
 */
public record MeResponse(long staffId, String name, StaffRole role, long shopId, String shopName,
                         boolean passwordChangeRequired, boolean termsAgreementRequired, String termsVersion) {
}
