package com.wanted.chagok.domain.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.wanted.chagok.domain.account.entity.Staff;
import com.wanted.chagok.domain.account.repository.StaffRepository;
import com.wanted.chagok.global.auth.TestJwts;
import com.wanted.chagok.global.auth.TestShopProfile;
import com.wanted.chagok.global.auth.TestTermsAgreement;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.nio.charset.StandardCharsets;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/**
 * 정비사 계정 API 25·26·51을 실제 보안 필터·MySQL로 확인한다 (04 F-STF-01, L1~L4·L13·L16, X15·X16, 08 8.1). 발급한 계정으로 로그인해 임시 비밀번호
 * 상태가 걸리는지, 재발급이 이미 받은 토큰까지 막는지, 아이디가 다른 정비소와도 겹치지 않는지, 정비소 격리를 본다. 앱 전체가 뜨므로 MySQL이
 * 필요하다({@code ./gradlew dbTest}). 정비소·계정은 이 테스트가 넣고 롤백한다.
 */
@Tag("db")
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class StaffAccountDbTest {

    private static final String TEMP = "Temp#1234";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PasswordEncoder encoder;

    @Autowired
    private StaffRepository staffRepository;

    @PersistenceContext
    private EntityManager em;

    @Value("${chagok.jwt.secret}")
    private String secret;

    private final String suffix = UUID.randomUUID().toString().substring(0, 6);
    private long shopA;
    private long shopB;
    private long ownerA;
    private long mechanicA;
    private long ownerB;
    private long mechanicB;
    private String mechanicALogin;

    @BeforeEach
    void data() {
        shopA = insertShop("A정비소" + suffix);
        shopB = insertShop("B정비소" + suffix);
        mechanicALogin = "ma" + suffix;
        ownerA = insertStaff(shopA, "oa" + suffix, "박사장", "OWNER", false);
        mechanicA = insertStaff(shopA, mechanicALogin, "김정비", "MECHANIC", false);
        ownerB = insertStaff(shopB, "ob" + suffix, "최사장", "OWNER", false);
        mechanicB = insertStaff(shopB, "mb" + suffix, "타정비소사람", "MECHANIC", false);
        TestTermsAgreement.agreeAllOwners(jdbc);
        TestShopProfile.completeAll(jdbc);
    }

    @Test
    @DisplayName("L1·L3: 6자·20자 아이디로 발급되고(역할 MECHANIC·임시 비밀번호·활성, 해시만 저장), 같은 아이디는 다른 정비소 사장이어도 409이며 계정이 늘지 않는다")
    void createAndDuplicate() throws Exception {
        String owner = token(ownerA, shopA, "OWNER");
        String sixChars = "k" + suffix.substring(0, 5);
        String twentyChars = ("m" + suffix + "_abcdefghijklmnop").substring(0, 20);

        long id = createOk(owner, sixChars, "이정비");
        createOk(owner, twentyChars, "정비사20");
        assertThat(jdbc.queryForObject("SELECT role FROM staff WHERE id = ?", String.class, id)).isEqualTo("MECHANIC");
        assertThat(jdbc.queryForObject("SELECT shop_id FROM staff WHERE id = ?", Long.class, id)).isEqualTo(shopA);
        assertThat(jdbc.queryForObject("SELECT password_change_required FROM staff WHERE id = ?", Boolean.class, id)).isTrue();
        assertThat(jdbc.queryForObject("SELECT active FROM staff WHERE id = ?", Boolean.class, id)).isTrue();
        assertThat(jdbc.queryForObject("SELECT password_hash FROM staff WHERE id = ?", String.class, id)).doesNotContain(TEMP);

        long before = jdbc.queryForObject("SELECT COUNT(*) FROM staff", Long.class);
        mvc.perform(post("/api/staff").header("Authorization", owner).contentType(MediaType.APPLICATION_JSON)
                .content(createBody(sixChars, "또정비", TEMP)))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("CONFLICT"));
        // 다른 정비소 사장이 같은 아이디를 쓰려 해도 전체에서 유일하다
        mvc.perform(post("/api/staff").header("Authorization", token(ownerB, shopB, "OWNER")).contentType(MediaType.APPLICATION_JSON)
                .content(createBody(sixChars, "또정비", TEMP)))
            .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM staff", Long.class)).isEqualTo(before);
    }

    @Test
    @DisplayName("L13·0.6: 발급한 정비사는 로그인되지만 임시 비밀번호 상태라 CRM이 403 PASSWORD_CHANGE_REQUIRED, 24로 바꾸면 열린다")
    void issuedMechanicMustChangePassword() throws Exception {
        String owner = token(ownerA, shopA, "OWNER");
        String loginId = "n" + suffix + "x";
        createOk(owner, loginId, "새정비");

        String issued = login(loginId, TEMP);
        mvc.perform(get("/api/items").header("Authorization", issued))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error.code").value("PASSWORD_CHANGE_REQUIRED"));
        mvc.perform(post("/api/me/password").header("Authorization", issued).contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"" + TEMP + "\",\"newPassword\":\"NewPass#99\"}"))
            .andExpect(status().isOk());
        mvc.perform(get("/api/items").header("Authorization", issued)).andExpect(status().isOk());
    }

    @Test
    @DisplayName("L13: 재발급하면 이미 받은 토큰이 다음 요청부터 403 PASSWORD_CHANGE_REQUIRED, 새 임시 비밀번호로만 로그인, 기록·계정은 그대로")
    void resetBlocksExistingTokenAndKeepsAccount() throws Exception {
        String owner = token(ownerA, shopA, "OWNER");
        String mechanic = login(mechanicALogin, TEMP);
        mvc.perform(get("/api/items").header("Authorization", mechanic)).andExpect(status().isOk());

        mvc.perform(post("/api/staff/" + mechanicA + "/password-reset").header("Authorization", owner)
                .contentType(MediaType.APPLICATION_JSON).content("{\"temporaryPassword\":\"Reset#5678\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data").isEmpty())
            .andExpect(content().string(not(containsString("Reset#5678"))));

        mvc.perform(get("/api/items").header("Authorization", mechanic))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error.code").value("PASSWORD_CHANGE_REQUIRED"));
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"loginId\":\"" + mechanicALogin + "\",\"password\":\"" + TEMP + "\"}"))
            .andExpect(status().isUnauthorized());
        login(mechanicALogin, "Reset#5678");
        em.flush();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM staff WHERE shop_id = ?", Long.class, shopA)).isEqualTo(2L);
    }

    @Test
    @DisplayName("X15·L13: 51에 B 정비소 정비사 → 404(그대로), 사장 계정 → 400, 비활성 정비사 → 400, 없는 id → 404")
    void resetRejections() throws Exception {
        String owner = token(ownerA, shopA, "OWNER");
        String body = "{\"temporaryPassword\":\"Reset#5678\"}";
        String hashB = jdbc.queryForObject("SELECT password_hash FROM staff WHERE id = ?", String.class, mechanicB);

        mvc.perform(post("/api/staff/" + mechanicB + "/password-reset").header("Authorization", owner)
                .contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isNotFound());
        assertThat(jdbc.queryForObject("SELECT password_hash FROM staff WHERE id = ?", String.class, mechanicB)).isEqualTo(hashB);
        mvc.perform(post("/api/staff/999999999/password-reset").header("Authorization", owner)
                .contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isNotFound());
        mvc.perform(post("/api/staff/" + ownerA + "/password-reset").header("Authorization", owner)
                .contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("staffId"));
        jdbc.update("UPDATE staff SET active = FALSE WHERE id = ?", mechanicA);
        em.clear();
        mvc.perform(post("/api/staff/" + mechanicA + "/password-reset").header("Authorization", owner)
                .contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("staffId"));
    }

    @Test
    @DisplayName("25·X15: 사장은 자기 정비소의 활성 계정만 id 순으로 보고(다른 정비소·비활성 제외), 값은 4개뿐이다")
    void listIsIsolated() throws Exception {
        long inactive = insertStaff(shopA, "ia" + suffix, "퇴사자", "MECHANIC", false);
        jdbc.update("UPDATE staff SET active = FALSE WHERE id = ?", inactive);
        em.clear();

        String body = mvc.perform(get("/api/staff").param("shopId", String.valueOf(shopB))
                .header("Authorization", token(ownerA, shopA, "OWNER")))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.length()").value(2))
            .andExpect(jsonPath("$.data[0].staffId").value(ownerA))
            .andExpect(jsonPath("$.data[1].staffId").value(mechanicA))
            .andExpect(jsonPath("$.data[0].passwordHash").doesNotExist())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(JsonPath.<java.util.Map<String, Object>>read(body, "$.data[0]")).containsOnlyKeys("staffId", "loginId", "name", "role");
    }

    @Test
    @DisplayName("X16·역할: 정비사 토큰·서비스 관리자 토큰으로 25·26·51 → 403이고 아무것도 바뀌지 않는다")
    void forbiddenForMechanicAndAdmin() throws Exception {
        long before = jdbc.queryForObject("SELECT COUNT(*) FROM staff", Long.class);
        String hash = jdbc.queryForObject("SELECT password_hash FROM staff WHERE id = ?", String.class, mechanicA);
        String admin = "Bearer " + TestJwts.sign(secret, TestJwts.admin(1, Instant.now().plusSeconds(3_600)));
        for (String token : new String[] {token(mechanicA, shopA, "MECHANIC"), admin}) {
            mvc.perform(get("/api/staff").header("Authorization", token)).andExpect(status().isForbidden());
            mvc.perform(post("/api/staff").header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                    .content(createBody("zz" + suffix + "q", "x", TEMP)))
                .andExpect(status().isForbidden());
            mvc.perform(post("/api/staff/" + mechanicA + "/password-reset").header("Authorization", token)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"temporaryPassword\":\"Reset#5678\"}"))
                .andExpect(status().isForbidden());
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM staff", Long.class)).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT password_hash FROM staff WHERE id = ?", String.class, mechanicA)).isEqualTo(hash);
    }

    @Test
    @DisplayName("L16: 26·51이 거절돼도 응답에 비밀번호 원문이 없다")
    void rejectedResponsesDoNotEchoPassword() throws Exception {
        String owner = token(ownerA, shopA, "OWNER");
        mvc.perform(post("/api/staff").header("Authorization", owner).contentType(MediaType.APPLICATION_JSON)
                .content(createBody("zz" + suffix + "q", "x", "weak pass")))
            .andExpect(status().isBadRequest())
            .andExpect(content().string(not(containsString("weak pass"))));
        mvc.perform(post("/api/staff/" + mechanicA + "/password-reset").header("Authorization", owner)
                .contentType(MediaType.APPLICATION_JSON).content("{\"temporaryPassword\":\"weak pass\"}"))
            .andExpect(status().isBadRequest())
            .andExpect(content().string(not(containsString("weak pass"))));
    }

    @Test
    @DisplayName("동시 실행: 비밀번호 변경·재발급이 읽은 뒤 다른 요청이 비활성화를 커밋해도, UPDATE는 바뀐 칸만 써서 계정을 되살리지 않는다(@DynamicUpdate, CodeRabbit PR #128)")
    void passwordWriteDoesNotReactivateConcurrentlyDeactivatedStaff() {
        Staff changed = staffRepository.findById(mechanicA).orElseThrow(); // 비밀번호 변경(24)이 active=true로 읽은 상태
        assertThat(changed.isActive()).isTrue();
        jdbc.update("UPDATE staff SET active = FALSE WHERE id = ?", mechanicA); // 그 사이 50이 커밋된 것과 같은 DB 상태

        changed.changePassword(encoder.encode("New#12345"));
        em.flush();

        assertThat(jdbc.queryForObject("SELECT active FROM staff WHERE id = ?", Boolean.class, mechanicA)).isFalse();
        assertThat(jdbc.queryForObject("SELECT password_change_required FROM staff WHERE id = ?", Boolean.class, mechanicA)).isFalse();
        // 바뀐 칸(비밀번호 해시)은 실제로 저장됐다 — active만 안 쓰고 나머지는 쓴다는 것을 함께 확인한다
        String saved = jdbc.queryForObject("SELECT password_hash FROM staff WHERE id = ?", String.class, mechanicA);
        assertThat(encoder.matches("New#12345", saved)).isTrue();

        // 재발급(51)도 같은 칸 규칙이다: 읽은 뒤 비활성화가 커밋돼도 active를 되돌리지 않는다.
        em.clear();
        Staff reset = staffRepository.findById(ownerA).orElseThrow();
        jdbc.update("UPDATE staff SET active = FALSE WHERE id = ?", ownerA);
        reset.resetToTemporary(encoder.encode(TEMP));
        em.flush();

        assertThat(jdbc.queryForObject("SELECT active FROM staff WHERE id = ?", Boolean.class, ownerA)).isFalse();
        assertThat(jdbc.queryForObject("SELECT password_change_required FROM staff WHERE id = ?", Boolean.class, ownerA)).isTrue();
    }

    // ---- helpers ----

    private static String createBody(String loginId, String name, String password) {
        return "{\"loginId\":\"" + loginId + "\",\"name\":\"" + name + "\",\"temporaryPassword\":\"" + password + "\"}";
    }

    private long createOk(String owner, String loginId, String name) throws Exception {
        String body = mvc.perform(post("/api/staff").header("Authorization", owner).contentType(MediaType.APPLICATION_JSON)
                .content(createBody(loginId, name, TEMP)))
            .andExpect(status().isOk())
            .andExpect(content().string(not(containsString(TEMP))))
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return JsonPath.<Number>read(body, "$.data.staffId").longValue();
    }

    private String token(long staffId, long shopId, String role) {
        return "Bearer " + TestJwts.sign(secret, TestJwts.staff(staffId, shopId, role, Instant.now().plusSeconds(3_600)));
    }

    private String login(String loginId, String password) throws Exception {
        String body = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"loginId\":\"" + loginId + "\",\"password\":\"" + password + "\"}"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return "Bearer " + JsonPath.<String>read(body, "$.data.accessToken");
    }

    private long insertShop(String name) {
        jdbc.update("INSERT INTO shop (name, phone, created_at) VALUES (?, ?, ?)", name, "02-000-0000", LocalDateTime.now());
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private long insertStaff(long shop, String loginId, String name, String role, boolean passwordChangeRequired) {
        jdbc.update("INSERT INTO staff (shop_id, login_id, password_hash, name, role, password_change_required, created_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
            shop, loginId, encoder.encode(TEMP), name, role, passwordChangeRequired, LocalDateTime.now());
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }
}
