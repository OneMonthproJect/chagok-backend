package com.wanted.chagok.screen.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

/**
 * API 32의 「사장 아이디가 중복이면 정비소·기본 기준표도 만들지 않는다」(08 8.1 32, 한 트랜잭션, L3)를 실제 커밋·롤백으로 본다.
 * {@link ShopOpenDbTest}는 {@code @Transactional}이라 서비스가 테스트 트랜잭션에 합류해, 롤백이 테스트가 끝날 때까지 미뤄져 이것을 볼 수 없다.
 * 그래서 이 테스트는 롤백 없이 실제로 커밋하고, 끝에 직접 지운다. 앱 전체가 뜨므로 MySQL이 필요하다({@code ./gradlew dbTest}).
 */
@Tag("db")
@SpringBootTest
@AutoConfigureMockMvc
class ShopOpenRollbackDbTest {

    private static final String TEMP = "Temp#1234";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PasswordEncoder encoder;

    private final String suffix = UUID.randomUUID().toString().substring(0, 8);
    private final String adminLogin = "adm_" + suffix;
    private final String existingLogin = "own_" + suffix;
    private long existingShop;

    @AfterEach
    void cleanUp() {
        // 이 테스트가 커밋한 것만 지운다(새 정비소가 잘못 만들어졌다면 그것도 이름으로 찾아 지워 다음 테스트를 오염시키지 않는다)
        jdbc.update("DELETE FROM service_item WHERE shop_id IN (SELECT id FROM shop WHERE name = ?)", "새길" + suffix);
        jdbc.update("DELETE FROM staff WHERE shop_id IN (SELECT id FROM shop WHERE name = ?)", "새길" + suffix);
        jdbc.update("DELETE FROM shop WHERE name = ?", "새길" + suffix);
        jdbc.update("DELETE FROM staff WHERE login_id = ?", existingLogin);
        jdbc.update("DELETE FROM shop WHERE name = ?", "기존" + suffix);
        jdbc.update("DELETE FROM platform_admin WHERE login_id = ?", adminLogin);
    }

    @Test
    @DisplayName("L3: 사장 아이디가 다른 정비소에 이미 있으면 409 CONFLICT이고, 정비소·사장·기준표가 하나도 남지 않는다")
    void duplicateOwnerLoginLeavesNothing() throws Exception {
        jdbc.update("INSERT INTO shop (name, phone, created_at) VALUES (?, ?, ?)", "기존" + suffix, "02-000-0000", LocalDateTime.now());
        existingShop = jdbc.queryForObject("SELECT id FROM shop WHERE name = ?", Long.class, "기존" + suffix);
        jdbc.update("INSERT INTO staff (shop_id, login_id, password_hash, name, role, password_change_required, created_at) VALUES (?, ?, ?, ?, 'OWNER', FALSE, ?)",
            existingShop, existingLogin, encoder.encode(TEMP), existingLogin, LocalDateTime.now());
        jdbc.update("INSERT INTO platform_admin (login_id, password_hash, name, created_at) VALUES (?, ?, ?, ?)",
            adminLogin, encoder.encode(TEMP), "관리자", LocalDateTime.now());
        String adminBody = mvc.perform(post("/api/admin/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"loginId\":\"" + adminLogin + "\",\"password\":\"" + TEMP + "\"}"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String admin = "Bearer " + JsonPath.<String>read(adminBody, "$.data.accessToken");

        long shopsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM shop", Long.class);
        long staffBefore = jdbc.queryForObject("SELECT COUNT(*) FROM staff", Long.class);
        long itemsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM service_item", Long.class);

        mvc.perform(post("/api/admin/shops").header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "name": "새길%s", "phone": "02-0000-0003", "brn": "%s", "shopAddress": "서울시 새길구 새길로 1",
                      "owner": { "loginId": "%s", "name": "정사장", "temporaryPassword": "%s" }
                    }
                    """.formatted(suffix, com.wanted.chagok.domain.shop.TestBrns.unique(), existingLogin, TEMP)))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("CONFLICT"))
            .andExpect(jsonPath("$.error.fieldErrors.length()").value(0)); // 사업자등록번호 중복(D-104, fieldErrors brn)이 아니라 아이디 중복

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM shop WHERE name = ?", Long.class, "새길" + suffix)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM shop", Long.class)).isEqualTo(shopsBefore);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM staff", Long.class)).isEqualTo(staffBefore);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM service_item", Long.class)).isEqualTo(itemsBefore);
    }
}
