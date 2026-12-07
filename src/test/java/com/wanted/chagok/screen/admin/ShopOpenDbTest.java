package com.wanted.chagok.screen.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.wanted.chagok.domain.shop.TestBrns;
import com.wanted.chagok.global.auth.TestShopProfile;
import com.wanted.chagok.global.auth.TestTermsAgreement;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
import org.springframework.transaction.annotation.Transactional;

/**
 * API 32를 실제 보안 필터·MySQL로 이어서 본다 (08 8.1 32, F-ADM-01, L1~L4·L7·L16, X18). 서비스 관리자만 부를 수 있고, 정비소·사장 계정·기본
 * 기준표 6행이 함께 만들어지며, 만든 사장은 임시 비밀번호로 로그인해 비밀번호 변경 단계를 거친다. 앱 전체가 뜨므로 MySQL이 필요하다
 * ({@code ./gradlew dbTest}). 트랜잭션이 롤백한다 — 아이디 중복 때 정비소도 안 만들어지는지는 롤백 없이 커밋을 보는
 * {@link ShopOpenRollbackDbTest}가 본다.
 */
@Tag("db")
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ShopOpenDbTest {

    private static final String TEMP = "Temp#1234";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PasswordEncoder encoder;

    @jakarta.persistence.PersistenceContext
    private jakarta.persistence.EntityManager em;

    private final String suffix = UUID.randomUUID().toString().substring(0, 8);
    // D-104: 커밋하는 다른 DB 시험이 남긴 정비소와 겹치지 않는 번호
    private final String brn = TestBrns.unique();

    private String body(String loginId, String brn) {
        return """
            {
              "name": "새길%s",
              "phone": "02-0000-0003",
              "brn": "%s",
              "shopAddress": "서울시 새길구 새길로 1",
              "owner": { "loginId": "%s", "name": "정사장", "temporaryPassword": "%s" }
            }
            """.formatted(suffix, brn, loginId, TEMP);
    }

    @Test
    @DisplayName("32: 정비소 + 사장 계정 + 기본 기준표 6행이 함께 만들어지고, 사업자등록번호는 숫자만 저장된다 (L1·L4 정상)")
    void opensShopOwnerAndDefaultItems() throws Exception {
        String ownerLogin = "own_" + suffix;
        long adminId = insertAdmin();

        String response = mvc.perform(post("/api/admin/shops").header("Authorization", adminToken())
                .contentType(MediaType.APPLICATION_JSON).content(body(ownerLogin, " " + TestBrns.hyphenated(brn) + " ")))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.data.shopId").isNumber())
            .andExpect(jsonPath("$.data.ownerStaffId").isNumber())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        em.flush(); // MockMvc 요청은 테스트 트랜잭션에 합류하므로, JDBC로 읽기 전에 변경을 DB에 내보낸다
        long shopId = ((Number) JsonPath.read(response, "$.data.shopId")).longValue();
        long ownerStaffId = ((Number) JsonPath.read(response, "$.data.ownerStaffId")).longValue();

        Map<String, Object> shop = jdbc.queryForMap("SELECT name, phone, status, brn, shop_address, created_by_admin_id, created_at FROM shop WHERE id = ?", shopId);
        assertThat(shop.get("name")).isEqualTo("새길" + suffix);
        assertThat(shop.get("status")).isEqualTo("ACTIVE");
        assertThat(shop.get("brn")).isEqualTo(brn); // 하이픈·앞뒤 공백 없이 숫자 10자리
        assertThat(shop.get("shop_address")).isEqualTo("서울시 새길구 새길로 1");
        assertThat(shop.get("created_at")).isNotNull();
        assertThat(((Number) shop.get("created_by_admin_id")).longValue()).isEqualTo(adminId); // 개설한 서비스 관리자(토큰의 adminId)

        Map<String, Object> owner = jdbc.queryForMap("SELECT shop_id, login_id, role, password_change_required, active, password_hash FROM staff WHERE id = ?", ownerStaffId);
        assertThat(((Number) owner.get("shop_id")).longValue()).isEqualTo(shopId);
        assertThat(owner.get("login_id")).isEqualTo(ownerLogin);
        assertThat(owner.get("role")).isEqualTo("OWNER");
        assertThat(owner.get("password_change_required")).isIn(true, 1, 1L);
        assertThat(owner.get("active")).isIn(true, 1, 1L);
        assertThat((String) owner.get("password_hash")).isNotEqualTo(TEMP).startsWith("$2"); // 원문이 아니라 BCrypt 해시

        List<Map<String, Object>> items = jdbc.queryForList(
            "SELECT code, name, cycle_months, cycle_km, active, sort_order FROM service_item WHERE shop_id = ? ORDER BY sort_order", shopId);
        assertThat(items).extracting(row -> row.get("code"))
            .containsExactly("ENGINE_OIL", "AIR_CLEANER", "AC_FILTER", "BRAKE_PAD", "TIRE", "BATTERY");
        assertThat(items).extracting(row -> ((Number) row.get("cycle_km")).intValue()).containsExactly(10000, 15000, 10000, 20000, 10000, 60000);
        assertThat(items).extracting(row -> ((Number) row.get("cycle_months")).intValue()).containsExactly(6, 12, 6, 12, 6, 36);
        assertThat(items).allSatisfy(row -> assertThat(row.get("active")).isIn(true, 1, 1L));
        // 사장 한 명뿐이고 다른 정비소 데이터는 건드리지 않는다
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM staff WHERE shop_id = ?", Long.class, shopId)).isEqualTo(1L);
        // L16: 응답에 임시 비밀번호·해시가 없다
        assertThat(response).doesNotContain(TEMP).doesNotContain("$2");
    }

    @Test
    @DisplayName("32 → 새 사장이 임시 비밀번호로 로그인하면 03은 200이지만 그 밖은 403 PASSWORD_CHANGE_REQUIRED (L7), 31 목록에도 나온다")
    void newOwnerMustChangePassword() throws Exception {
        String ownerLogin = "own_" + suffix;
        String admin = adminToken();
        mvc.perform(post("/api/admin/shops").header("Authorization", admin)
                .contentType(MediaType.APPLICATION_JSON).content(body(ownerLogin, brn)))
            .andExpect(status().isOk());

        String loginBody = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"loginId\":\"" + ownerLogin + "\",\"password\":\"" + TEMP + "\"}"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String token = "Bearer " + JsonPath.<String>read(loginBody, "$.data.accessToken");

        mvc.perform(get("/api/me").header("Authorization", token))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.passwordChangeRequired").value(true));
        mvc.perform(get("/api/items").header("Authorization", token))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error.code").value("PASSWORD_CHANGE_REQUIRED"));

        String list = mvc.perform(get("/api/admin/shops").header("Authorization", admin))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(JsonPath.<List<String>>read(list, "$.data[*].name")).contains("새길" + suffix);
    }

    @Test
    @DisplayName("32: 어긋난 입력은 400 INVALID_INPUT + 칸별 fieldErrors이고 아무것도 만들지 않는다 (L2·L4 경계, brn·shopAddress)")
    void invalidInputCreatesNothing() throws Exception {
        long shopsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM shop", Long.class);
        long staffBefore = jdbc.queryForObject("SELECT COUNT(*) FROM staff", Long.class);
        String bad = """
            { "name": "새길%s", "phone": "02-0000-0003", "brn": "123-45",
              "owner": { "loginId": "Owner", "name": "정사장", "temporaryPassword": "short" } }
            """.formatted(suffix);

        mvc.perform(post("/api/admin/shops").header("Authorization", adminToken())
                .contentType(MediaType.APPLICATION_JSON).content(bad))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
            .andExpect(jsonPath("$.error.fieldErrors[?(@.field=='brn')].reason").value("사업자등록번호는 숫자 10자리로 입력해 주세요."))
            .andExpect(jsonPath("$.error.fieldErrors[?(@.field=='shopAddress')].reason").value("필수 입력입니다."))
            .andExpect(jsonPath("$.error.fieldErrors[?(@.field=='owner.loginId')]").exists())
            .andExpect(jsonPath("$.error.fieldErrors[?(@.field=='owner.temporaryPassword')]").exists());
        em.flush();

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM shop", Long.class)).isEqualTo(shopsBefore);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM staff", Long.class)).isEqualTo(staffBefore);
    }

    @Test
    @DisplayName("X18: 사장·정비사 토큰으로 32 → 403 FORBIDDEN, 토큰 없음 401, 아무것도 만들지 않는다")
    void ownerAndMechanicTokensAreForbidden() throws Exception {
        long shop = insertShop("기존" + suffix);
        insertStaff(shop, "own0_" + suffix, "OWNER");
        insertStaff(shop, "mec0_" + suffix, "MECHANIC");
        TestTermsAgreement.agreeAllOwners(jdbc); // 이 사장이 약관 단계에 걸리지 않게(확인을 끄지 않는다)
        TestShopProfile.completeAll(jdbc); // 사업장정보 단계(P2-E1 0.6 5번)도 같은 이유
        long shopsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM shop", Long.class);

        for (String login : List.of("own0_" + suffix, "mec0_" + suffix)) {
            String loginBody = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                    .content("{\"loginId\":\"" + login + "\",\"password\":\"" + TEMP + "\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            String token = "Bearer " + JsonPath.<String>read(loginBody, "$.data.accessToken");
            mvc.perform(post("/api/admin/shops").header("Authorization", token)
                    .contentType(MediaType.APPLICATION_JSON).content(body("own_" + suffix, brn)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
        }
        mvc.perform(post("/api/admin/shops").contentType(MediaType.APPLICATION_JSON).content(body("own_" + suffix, brn)))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.error.code").value("AUTH_REQUIRED"));
        em.flush();

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM shop", Long.class)).isEqualTo(shopsBefore);
    }

    // ---- helpers ----

    private long insertAdmin() {
        jdbc.update("INSERT INTO platform_admin (login_id, password_hash, name, created_at) VALUES (?, ?, ?, ?)",
            "adm_" + suffix, encoder.encode(TEMP), "관리자", LocalDateTime.now());
        return jdbc.queryForObject("SELECT id FROM platform_admin WHERE login_id = ?", Long.class, "adm_" + suffix);
    }

    private String adminToken() throws Exception {
        if (jdbc.queryForObject("SELECT COUNT(*) FROM platform_admin WHERE login_id = ?", Long.class, "adm_" + suffix) == 0) {
            insertAdmin();
        }
        String body = mvc.perform(post("/api/admin/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"loginId\":\"adm_" + suffix + "\",\"password\":\"" + TEMP + "\"}"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return "Bearer " + JsonPath.<String>read(body, "$.data.accessToken");
    }

    private long insertShop(String name) {
        jdbc.update("INSERT INTO shop (name, phone, created_at) VALUES (?, ?, ?)", name, "02-000-0000", LocalDateTime.now());
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private void insertStaff(long shop, String loginId, String role) {
        jdbc.update("""
            INSERT INTO staff (shop_id, login_id, password_hash, name, role, password_change_required, created_at)
            VALUES (?, ?, ?, ?, ?, FALSE, ?)
            """, shop, loginId, encoder.encode(TEMP), loginId, role, LocalDateTime.now());
    }
}
