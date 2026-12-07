package com.wanted.chagok.screen.stats;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wanted.chagok.global.auth.TestJwts;
import com.wanted.chagok.global.auth.TestShopProfile;
import com.wanted.chagok.global.auth.TestTermsAgreement;
import com.wanted.chagok.global.web.ShopResponseCache;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/**
 * API 30의 응답 캐시를 <b>실제 MySQL·실제 서비스·실제 보안 체인</b>으로 확인한다(L3: 정비소 격리, chagok-docs 08 0.1).
 * 다른 DB 시험은 캐시를 끄고({@code ttl-seconds=0}) 도는데, 이 시험만 60초로 켠다(그래서 별도 Spring 컨텍스트).
 * 테스트 트랜잭션 안에서 픽스처를 넣고 끝나면 롤백한다. 기간은 2025-11-01 ~ 2025-11-30(오늘과 무관한 과거).
 *
 * <p>A 정비소는 기간 안 신규 고객 2명, B 정비소는 1명이다. 값이 달라서 캐시가 정비소를 섞으면 바로 드러난다.
 */
@Tag("db")
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@TestPropertySource(properties = "chagok.response-cache.ttl-seconds=60")
class CustomerStatsCacheDbTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ShopResponseCache cache;

    @Value("${chagok.jwt.secret}")
    private String secret;

    private final String suffix = UUID.randomUUID().toString().substring(0, 8);
    private long shopA;
    private long staffA;
    private long shopB;
    private long staffB;
    private int seq;

    @BeforeEach
    void fixtures() {
        cache.evictAll();
        shopA = insert("INSERT INTO shop (name, phone, created_at) VALUES (?, ?, ?)", "캐시A" + suffix, "02-000-0000", at(2025, 1, 1));
        staffA = staff(shopA, "a");
        customer(shopA, at(2025, 11, 5));
        customer(shopA, at(2025, 11, 6));
        shopB = insert("INSERT INTO shop (name, phone, created_at) VALUES (?, ?, ?)", "캐시B" + suffix, "02-000-0001", at(2025, 1, 1));
        staffB = staff(shopB, "b");
        customer(shopB, at(2025, 11, 7));
        TestTermsAgreement.agreeAllOwners(jdbc);
        TestShopProfile.completeAll(jdbc);
    }

    @Test
    @DisplayName("같은 정비소·같은 기간의 두 번째 조회는 캐시(DB를 직접 바꿔도 그대로), 다른 정비소는 자기 값이고 섞이지 않는다")
    void cachedPerShopAndNotMixed() throws Exception {
        mvc.perform(statsA()).andExpect(status().isOk()).andExpect(jsonPath("$.data.newCustomers").value(2));
        customer(shopA, at(2025, 11, 8));   // API 밖에서 바꿈 — 최대 60초 뒤에 보인다(08 0.1)
        mvc.perform(statsA()).andExpect(jsonPath("$.data.newCustomers").value(2));

        mvc.perform(get("/api/stats/customers").param("from", "2025-11-01").param("to", "2025-11-30")
                .header("Authorization", token(staffB, shopB)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.newCustomers").value(1));
        mvc.perform(statsA()).andExpect(jsonPath("$.data.newCustomers").value(2));
    }

    @Test
    @DisplayName("그 정비소의 캐시가 비면(쓰기 요청 뒤) 새 값을 계산하고, 다른 정비소 캐시는 그대로다")
    void evictOnlyThatShop() throws Exception {
        mvc.perform(statsA()).andExpect(jsonPath("$.data.newCustomers").value(2));
        mvc.perform(statsB()).andExpect(jsonPath("$.data.newCustomers").value(1));
        customer(shopA, at(2025, 11, 8));
        customer(shopB, at(2025, 11, 8));

        cache.evict(shopA);   // 쓰기 요청 때 ShopCacheEvictionFilter가 하는 일

        mvc.perform(statsA()).andExpect(jsonPath("$.data.newCustomers").value(3));
        mvc.perform(statsB()).andExpect(jsonPath("$.data.newCustomers").value(1));
    }

    @Test
    @DisplayName("from > to 400은 캐시되지 않는다 — 같은 정비소의 올바른 기간은 그대로 200")
    void errorIsNotCached() throws Exception {
        for (int i = 0; i < 2; i++) {
            mvc.perform(get("/api/stats/customers").param("from", "2025-12-01").param("to", "2025-11-01")
                    .header("Authorization", token(staffA, shopA)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("INVALID_INPUT"));
        }
        mvc.perform(statsA()).andExpect(status().isOk()).andExpect(jsonPath("$.data.newCustomers").value(2));
    }

    // ------------------------------------------------------------------ helpers

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder statsA() {
        return get("/api/stats/customers").param("from", "2025-11-01").param("to", "2025-11-30")
            .header("Authorization", token(staffA, shopA));
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder statsB() {
        return get("/api/stats/customers").param("from", "2025-11-01").param("to", "2025-11-30")
            .header("Authorization", token(staffB, shopB));
    }

    private String token(long staffId, long shopId) {
        return "Bearer " + TestJwts.sign(secret, TestJwts.staff(staffId, shopId, "OWNER", Instant.now().plusSeconds(3600)));
    }

    private static LocalDateTime at(int y, int m, int d) {
        return LocalDateTime.of(y, m, d, 9, 0);
    }

    private long staff(long shopId, String tag) {
        return insert("INSERT INTO staff (shop_id, login_id, password_hash, name, role, created_at) VALUES (?, ?, ?, ?, ?, ?)",
            shopId, "t_cc_" + tag + suffix, "x", "사장", "OWNER", at(2025, 1, 1));
    }

    private long customer(long shopId, LocalDateTime createdAt) {
        return insert("INSERT INTO customer (shop_id, name, phone, consent, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?)",
            shopId, "캐시고객" + (++seq), "010-0000-0000", true, createdAt, createdAt);
    }

    private long insert(String sql, Object... args) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            for (int i = 0; i < args.length; i++) {
                ps.setObject(i + 1, args[i]);
            }
            return ps;
        }, keys);
        return keys.getKey().longValue();
    }
}
