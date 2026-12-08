package com.wanted.chagok.screen.stats;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wanted.chagok.global.auth.TestJwts;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDate;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/**
 * API 30 (08 8.2, 04 F-STAT-01)을 실제 MySQL·실제 customer·maintenance 구현·HTTP로 확인한다. 테스트 트랜잭션 안에서 픽스처를 넣고 끝나면
 * 롤백한다. 기간은 2025-11-01 ~ 2025-11-30(오늘과 무관한 과거). 다른 정비소(B)에도 같은 날짜의 고객·방문을 넣어 섞이지 않는지(격리) 본다.
 *
 * <p>A 정비소 픽스처
 * <ul>
 *   <li>신규: 11-01 00:00 등록(첫날 포함), 11-30 23:59 등록(끝날 포함) → 2명. 10-31 23:59·12-01 00:00 등록은 아님</li>
 *   <li>재방문 ○: 10-05 + 11-10 방문(외부가 아닌 기록)</li>
 *   <li>재방문 ×: 10월 방문이 <b>외부 기록만 있는 방문</b>이고 11월 방문 — 외부만 있는 방문은 세지 않으므로(05 POL-45)</li>
 *   <li>재방문 ×: 11월에만 같은 날 두 방문(서로 다른 visit_key)</li>
 * </ul>
 */
@Tag("db")
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class CustomerStatsHttpDbTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Value("${chagok.jwt.secret}")
    private String secret;

    private final String suffix = UUID.randomUUID().toString().substring(0, 8);
    private long shopA;
    private long staffA;
    private long itemA;
    private int seq;

    @BeforeEach
    void fixtures() {
        shopA = insert("INSERT INTO shop (name, phone, created_at) VALUES (?, ?, ?)", "집계A" + suffix, "02-000-0000", at(2025, 1, 1, 9));
        staffA = staff(shopA, "a");
        itemA = item(shopA);

        customer(shopA, at(2025, 11, 1, 0));    // 신규 (첫날 00:00)
        customer(shopA, at(2025, 11, 30, 23));  // 신규 (끝날)
        customer(shopA, LocalDateTime.of(2025, 10, 31, 23, 59));  // 아님
        customer(shopA, at(2025, 12, 1, 0));    // 아님

        long returning = vehicle(shopA, customer(shopA, at(2025, 1, 2, 9)));
        visit(shopA, staffA, itemA, returning, LocalDate.of(2025, 10, 5), "REPLACE", "SHOP");
        visit(shopA, staffA, itemA, returning, LocalDate.of(2025, 11, 10), "INSPECT", "SHOP");

        long externalBefore = vehicle(shopA, customer(shopA, at(2025, 1, 2, 9)));
        visit(shopA, staffA, itemA, externalBefore, LocalDate.of(2025, 10, 7), "EXTERNAL", "CUSTOMER_STATEMENT");
        visit(shopA, staffA, itemA, externalBefore, LocalDate.of(2025, 11, 12), "REPLACE", "SHOP");

        long twiceSameDay = vehicle(shopA, customer(shopA, at(2025, 1, 2, 9)));
        visit(shopA, staffA, itemA, twiceSameDay, LocalDate.of(2025, 11, 20), "REPLACE", "SHOP");
        visit(shopA, staffA, itemA, twiceSameDay, LocalDate.of(2025, 11, 20), "INSPECT", "SHOP");

        // B 정비소: 기간 안 신규 1명 + 재방문 1명 — A 집계에 섞이면 안 된다
        long shopB = insert("INSERT INTO shop (name, phone, created_at) VALUES (?, ?, ?)", "집계B" + suffix, "02-000-0001", at(2025, 1, 1, 9));
        long staffB = staff(shopB, "b");
        long itemB = item(shopB);
        customer(shopB, at(2025, 11, 15, 9));
        long otherReturning = vehicle(shopB, customer(shopB, at(2025, 1, 2, 9)));
        visit(shopB, staffB, itemB, otherReturning, LocalDate.of(2025, 10, 1), "REPLACE", "SHOP");
        visit(shopB, staffB, itemB, otherReturning, LocalDate.of(2025, 11, 1), "REPLACE", "SHOP");
        com.wanted.chagok.global.auth.TestTermsAgreement.agreeAllOwners(jdbc);
        com.wanted.chagok.global.auth.TestShopProfile.completeAll(jdbc);
    }

    @Test
    @DisplayName("2025-11: 신규 2명(첫날 00:00·끝날 포함), 재방문 1명(외부만 있는 이전 방문·처음 온 고객의 같은 날 두 방문 제외), 다른 정비소 섞임 없음")
    void novemberStats() throws Exception {
        mvc.perform(get("/api/stats/customers").param("from", "2025-11-01").param("to", "2025-11-30")
                .header("Authorization", ownerToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.newCustomers").value(2))
            .andExpect(jsonPath("$.data.returningCustomers").value(1));
    }

    @Test
    @DisplayName("2025-10-06 ~ 2025-11-30: 10-05 방문이 「이전」이라 재방문 1명, 10-07 외부 방문은 기간 안에 있어도 방문이 아니다")
    void periodStartsAfterFirstVisit() throws Exception {
        mvc.perform(get("/api/stats/customers").param("from", "2025-10-06").param("to", "2025-11-30")
                .header("Authorization", ownerToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.returningCustomers").value(1));
    }

    @Test
    @DisplayName("from > to → 400 INVALID_INPUT(from)")
    void fromAfterTo() throws Exception {
        mvc.perform(get("/api/stats/customers").param("from", "2025-12-01").param("to", "2025-11-01")
                .header("Authorization", ownerToken()))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("from"));
    }

    // ------------------------------------------------------------------ helpers

    private String ownerToken() {
        return "Bearer " + TestJwts.sign(secret, TestJwts.staff(staffA, shopA, "OWNER", Instant.now().plusSeconds(3600)));
    }

    private static LocalDateTime at(int y, int m, int d, int h) {
        return LocalDateTime.of(y, m, d, h, 0);
    }

    private long staff(long shopId, String tag) {
        return insert("INSERT INTO staff (shop_id, login_id, password_hash, name, role, created_at) VALUES (?, ?, ?, ?, ?, ?)",
            shopId, "t_st_" + tag + suffix, "x", "사장", "OWNER", at(2025, 1, 1, 9));
    }

    private long item(long shopId) {
        return insert("INSERT INTO service_item (shop_id, code, name, cycle_months, cycle_km, active, sort_order, created_at) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)", shopId, "ENGINE_OIL", "엔진오일", 6, 10_000, true, 1, at(2025, 1, 1, 9));
    }

    private long customer(long shopId, LocalDateTime createdAt) {
        return insert("INSERT INTO customer (shop_id, name, phone, consent, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?)",
            shopId, "집계고객" + (++seq), "010-0000-0000", true, createdAt, createdAt);
    }

    private long vehicle(long shopId, long customerId) {
        return insert("INSERT INTO vehicle (shop_id, customer_id, plate_number, created_at, updated_at) VALUES (?, ?, ?, ?, ?)",
            shopId, customerId, "ST" + suffix + (++seq), at(2025, 1, 2, 9), at(2025, 1, 2, 9));
    }

    /** 기록 한 행 = 방문 하나(visit_key 새로 만듦). */
    private void visit(long shopId, long staffId, long itemId, long vehicleId, LocalDate date, String type, String source) {
        LocalDateTime saved = date.atTime(11, 0);
        jdbc.update("INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, "
                + "record_type, source, staff_id, memo, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            shopId, vehicleId, itemId, UUID.randomUUID().toString(), date, null, type, source, staffId, null, saved, saved);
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
