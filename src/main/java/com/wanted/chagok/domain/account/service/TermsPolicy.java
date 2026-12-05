package com.wanted.chagok.domain.account.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 서비스 이용약관의 현재 버전 (08 03·52, 04 F-AUTH-04). 값은 서버 설정 {@code chagok.terms.version}이다 — 약관 전문이 확정되면 그 설정
 * 값만 바꾼다. 버전을 바꾸면 모든 정비소 사장이 다시 동의해야 한다(재동의 흐름 자체는 P1 범위 밖, D-61).
 */
@Component
public class TermsPolicy {

    private final String currentVersion;

    public TermsPolicy(@Value("${chagok.terms.version}") String currentVersion) {
        this.currentVersion = currentVersion;
    }

    public String currentVersion() {
        return currentVersion;
    }
}
