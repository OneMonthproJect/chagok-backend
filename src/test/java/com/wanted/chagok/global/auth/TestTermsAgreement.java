package com.wanted.chagok.global.auth;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 시연 시드({@code db/seed/demo_seed.sql})의 A·B 정비소는 약관 동의 기록이 있다(chagok-backend#259). 정비소 C(owner_c)는 최초 로그인 시험용이라
 * 일부러 동의 기록이 없다 — 그 흐름은 {@code DemoSeedShopProfileTest}가 본다. 시험이 직접 만든 정비소의 사장은 동의 기록이 없어 계정 상태 확인
 * (08 0.6의 4번)에서 403 {@code TERMS_AGREEMENT_REQUIRED}가 되므로, 사장으로 업무 API를 부르는 DB 테스트는 이 도우미로 동의 기록을 테스트
 * 트랜잭션 안에서 넣는다(끝나면 롤백). 동의 흐름 자체는 {@code AccountFlowDbTest}가 본다.
 */
public final class TestTermsAgreement {

    /**
     * {@code application.yaml}의 {@code chagok.terms.version} 기본값. 환경 변수 {@code TERMS_VERSION}을 주면 달라지므로 DB 테스트 환경에서는
     * 설정하지 않는다(어긋나면 {@code AccountFlowDbTest}의 버전 확인이 먼저 실패한다).
     */
    public static final String CURRENT_VERSION = "2026-11-23";

    private TestTermsAgreement() {
    }

    /** 한 정비소의 첫 사장에게 현재 약관 버전 동의 기록을 넣는다. 트랜잭션을 롤백하지 않는 테스트용이라 호출한 쪽이 지워야 한다. */
    public static void agreeShop(JdbcTemplate jdbc, long shopId) {
        jdbc.update("""
            INSERT INTO terms_agreement (shop_id, staff_id, terms_version, accepted_at, created_at)
            SELECT shop_id, MIN(id), ?, NOW(), NOW() FROM staff WHERE shop_id = ? AND role = 'OWNER' GROUP BY shop_id
            """, CURRENT_VERSION, shopId);
    }

    /** 사장이 있고 아직 동의 기록이 없는 모든 정비소에 현재 약관 버전 동의 기록을 넣는다(여러 번 불러도 안전). */
    public static void agreeAllOwners(JdbcTemplate jdbc) {
        jdbc.update("""
            INSERT INTO terms_agreement (shop_id, staff_id, terms_version, accepted_at, created_at)
            SELECT s.shop_id, MIN(s.id), ?, NOW(), NOW() FROM staff s
            WHERE s.role = 'OWNER'
              AND NOT EXISTS (SELECT 1 FROM terms_agreement t WHERE t.shop_id = s.shop_id AND t.terms_version = ?)
            GROUP BY s.shop_id
            """, CURRENT_VERSION, CURRENT_VERSION);
    }
}
