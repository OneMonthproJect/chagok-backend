package com.wanted.chagok.global.auth;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;

/**
 * 시드 없이 토큰만으로 정비소 API를 부르는 DB 테스트용 계정 한 벌 (08 0.6 1번: 이제 토큰의 계정 행이 있어야 한다). 정비소 하나, 사장(약관
 * 동의 기록 있음), 정비사를 넣는다. 트랜잭션을 롤백하는 테스트는 {@link #create}만, 롤백하지 않는 테스트(RANDOM_PORT)는 끝에 {@link #delete}로 지운다.
 */
public record TestAccountFixture(long shopId, long ownerId, long mechanicId) {

    public static TestAccountFixture create(JdbcTemplate jdbc) {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        long shop = insertReturningId(jdbc, "INSERT INTO shop (name, phone, created_at) VALUES (?, ?, ?)",
            "fixture-" + suffix, "02-000-0000", Timestamp.valueOf(LocalDateTime.now()));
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
        return insertReturningId(jdbc, "INSERT INTO staff (shop_id, login_id, password_hash, name, role, created_at) VALUES (?, ?, ?, ?, ?, ?)",
            shop, loginId, "x", loginId, role, Timestamp.valueOf(LocalDateTime.now()));
    }

    /**
     * INSERT가 만든 키를 같은 문장에서 받는다. 트랜잭션 밖({@code ErrorDispatchDbTest}·{@code StaffDeactivateConcurrencyDbTest})에서 부르면
     * {@code JdbcTemplate} 호출마다 풀에서 다른 연결을 빌릴 수 있어, 따로 부른 {@code SELECT LAST_INSERT_ID()}는 다른 연결의 값을 돌려줄 수 있다.
     */
    private static long insertReturningId(JdbcTemplate jdbc, String sql, Object... args) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            for (int i = 0; i < args.length; i++) {
                ps.setObject(i + 1, args[i]);
            }
            return ps;
        }, keys);
        return Objects.requireNonNull(keys.getKey(), "생성된 키 없음").longValue();
    }
}
