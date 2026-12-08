package com.wanted.chagok.global.auth;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * P2-E1 08 0.6 새 5번: 사업장 필수정보를 채우지 않은 정비소의 사장은 업무 API에서 403 {@code SHOP_PROFILE_REQUIRED}다. 시험이 넣은 정비소·시연 시드
 * 정비소에는 완료 시각이 없으므로, 사장으로 업무 API를 부르는 DB 테스트는 약관 동의({@link TestTermsAgreement})와 함께 이 도우미로 완료 상태를
 * 만든다(테스트 트랜잭션 안, 끝나면 롤백). 입력 흐름 자체는 {@code ShopProfileDbTest}가 본다.
 * <p>가드 통과용이다: 완료 시각만 채우고 대표자·주소·운영시간 같은 필수정보는 채우지 않으므로 67 {@code missingFields}는 그대로 남는다.
 */
public final class TestShopProfile {

    private TestShopProfile() {
    }

    /** 한 정비소를 완료 상태로 둔다. 트랜잭션을 롤백하지 않는 테스트용이라 호출한 쪽이 정비소를 지운다. */
    public static void complete(JdbcTemplate jdbc, long shopId) {
        jdbc.update("UPDATE shop SET profile_completed_at = NOW() WHERE id = ? AND profile_completed_at IS NULL", shopId);
    }

    /** 아직 완료 시각이 없는 모든 정비소를 완료 상태로 둔다(여러 번 불러도 안전). */
    public static void completeAll(JdbcTemplate jdbc) {
        jdbc.update("UPDATE shop SET profile_completed_at = NOW() WHERE profile_completed_at IS NULL");
    }
}
