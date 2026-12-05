package com.wanted.chagok.global.auth;

import java.time.LocalDateTime;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 시드 없이 토큰만으로 정비소 API를 부르는 DB 테스트용 계정 한 벌 (08 0.6 1번: 이제 토큰의 계정 행이 있어야 한다). 정비소 하나, 사장(약관
 * 동의 기록 있음), 정비사를 넣는다. 트랜잭션을 롤백하는 테스트는 {@link #create}만, 롤백하지 않는 테스트(RANDOM_PORT)는 끝에 {@link #delete}로 지운다.
 */
public record TestAccountFixture(long shopId, long ownerId, long mechanicId) {

    public static TestAccountFixture create(JdbcTemplate jdbc) {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        jdbc.update("INSERT INTO shop (name, phone, created_at) VALUES (?, ?, ?)", "fixture-" + suffix, "02-000-0000", LocalDateTime.now());
        long shop = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        long owner = insertStaff(jdbc, shop, "fo_" + suffix, "OWNER");
        long mechanic = insertStaff(jdbc, shop, "fm_" + suffix, "MECHANIC");
        TestTermsAgreement.agreeShop(jdbc, shop);
        TestShopProfile.complete(jdbc, shop);
        return new TestAccountFixture(shop, owner, mechanic);
    }

    public void delete(JdbcTemplate jdbc) {
        jdbc.update("DELETE FROM terms_agreement WHERE shop_id = ?", shopId);
        jdbc.update("DELETE FROM staff WHERE shop_id = ?", shopId);
        jdbc.update("DELETE FROM shop WHERE id = ?", shopId);
    }

    private static long insertStaff(JdbcTemplate jdbc, long shop, String loginId, String role) {
        jdbc.update("INSERT INTO staff (shop_id, login_id, password_hash, name, role, created_at) VALUES (?, ?, ?, ?, ?, ?)",
            shop, loginId, "x", loginId, role, LocalDateTime.now());
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }
}
