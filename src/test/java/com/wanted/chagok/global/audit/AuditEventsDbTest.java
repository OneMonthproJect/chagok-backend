package com.wanted.chagok.global.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.jayway.jsonpath.JsonPath;
import com.wanted.chagok.global.auth.TestJwts;
import com.wanted.chagok.global.auth.TestShopProfile;
import com.wanted.chagok.global.auth.TestTermsAgreement;
import java.nio.charset.StandardCharsets;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * 구조화 보안 감사 로그의 이벤트 16개가 실제 요청에서 계약대로 남는지 본다 (D-97 S2, chagok-docs#323 계약 B장 ⑤·⑥·⑩ + 확정본 ⓒ·ⓓ·ⓖ·ⓗ).
 * 로그를 붙잡아(ListAppender) 줄 전체를 비교하고, 민감한 값(비밀번호·토큰·loginId·이름·IP)이 어느 줄에도 없는지 마지막에 확인한다.
 *
 * <p>성공한 쓰기는 커밋 뒤에 남으므로(ⓓ) 테스트가 롤백으로 감싸면 줄이 나오지 않는다. 그래서 {@code @Transactional} 없이 실제로 커밋하고,
 * 이 테스트가 만든 행을 {@code @AfterEach}에서 직접 지운다({@code LifecycleApiDbTest}와 같다). 앱 전체가 뜨므로 MySQL이 필요하다(CI db-test).
 * 요청마다 접속 주소를 새로 줘서 로그인 시도 제한의 IP 기록이 다른 시험과 섞이지 않는다.
 */
@Tag("db")
@SpringBootTest
@AutoConfigureMockMvc
class AuditEventsDbTest {

    private static final String PASSWORD = "1234";
    private static final String WRONG = "wrong-pw-xyz";
    private static final String TEMP = "Temp1234!pw";
    private static final String NEW_PASSWORD = "Newpass1234!";
    private static final Pattern LINE = Pattern.compile(
        "^event=[A-Z_]+ result=(OK|DENIED|FAILED) actor=\\S+ role=\\S+ shop=\\S+ target=\\S+ reason=\\S+$");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Value("${chagok.jwt.secret}")
    private String secret;

    private final String suffix = UUID.randomUUID().toString().substring(0, 8);
    private final Instant later = Instant.now().plusSeconds(3_600);
    private final Logger audit = (Logger) LoggerFactory.getLogger("chagok.audit");
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private Level oldLevel;
    private int ipCounter = 10;

    private long shopA;
    private long ownerA;
    private long mechA;
    private long mechB;
    private long adminId;

    @BeforeEach
    void data() {
        oldLevel = audit.getLevel();
        audit.setLevel(Level.INFO);
        appender.start();
        audit.addAppender(appender);

        shopA = insertShop("감사A" + suffix);
        ownerA = insertStaff(shopA, "ao_" + suffix, "박사장", "OWNER");
        mechA = insertStaff(shopA, "am_" + suffix, "김정비", "MECHANIC");
        mechB = insertStaff(shopA, "an_" + suffix, "이정비", "MECHANIC");
        TestTermsAgreement.agreeShop(jdbc, shopA);
        TestShopProfile.complete(jdbc, shopA);
        adminId = insertReturningId("INSERT INTO platform_admin (login_id, password_hash, name, created_at) VALUES (?, ?, ?, ?)",
            "aa_" + suffix, passwordEncoder.encode(PASSWORD), "운영관리자", LocalDateTime.now());
        appender.list.clear();
    }

    @AfterEach
    void cleanUp() {
        audit.detachAppender(appender);
        audit.setLevel(oldLevel);
        List<Long> shops = jdbc.queryForList("SELECT id FROM shop WHERE name LIKE ?", Long.class, "%" + suffix);
        for (long shop : shops) {
            jdbc.update("DELETE FROM vehicle WHERE shop_id = ?", shop);
            jdbc.update("DELETE FROM customer_consent_history WHERE shop_id = ?", shop); // customer보다 먼저 (P2-B5 FK)
            jdbc.update("DELETE FROM customer WHERE shop_id = ?", shop);
            jdbc.update("DELETE FROM service_item WHERE shop_id = ?", shop);
            jdbc.update("DELETE FROM terms_agreement WHERE shop_id = ?", shop);
            jdbc.update("DELETE FROM staff WHERE shop_id = ?", shop);
            jdbc.update("DELETE FROM shop_change_log WHERE shop_id = ?", shop); // 54가 ADMIN 이력을 남긴다(D-104)
            jdbc.update("DELETE FROM shop WHERE id = ?", shop);
        }
        jdbc.update("DELETE FROM platform_admin WHERE id = ?", adminId);
    }

    // ---------------------------------------------------------------- 로그인·잠금

    @Test
    @DisplayName("LOGIN_SUCCESS: 사장 로그인은 actor=staff·역할·정비소, 서비스 관리자 로그인은 actor=admin·ADMIN·shop -")
    void loginSuccess() throws Exception {
        login("/api/auth/login", "ao_" + suffix, PASSWORD, 200);
        login("/api/admin/auth/login", "aa_" + suffix, PASSWORD, 200);

        assertThat(lines()).containsExactly(
            "event=LOGIN_SUCCESS result=OK actor=staff:" + ownerA + " role=OWNER shop=" + shopA + " target=- reason=-",
            "event=LOGIN_SUCCESS result=OK actor=admin:" + adminId + " role=ADMIN shop=- target=- reason=-");
    }

    @Test
    @DisplayName("LOGIN_FAILED: 있는 계정은 target=staff:{id}(관리자는 admin:{id}), 없는 아이디는 target=-, 틀린 비밀번호·loginId는 줄에 없다 (ⓖ)")
    void loginFailedWrongPassword() throws Exception {
        login("/api/auth/login", "am_" + suffix, WRONG, 401);
        login("/api/auth/login", "nobody_" + suffix, WRONG, 401);
        login("/api/admin/auth/login", "aa_" + suffix, WRONG, 401);
        login("/api/admin/auth/login", "nobody2_" + suffix, WRONG, 401);

        assertThat(lines()).containsExactly(
            "event=LOGIN_FAILED result=FAILED actor=anonymous role=- shop=- target=staff:" + mechA + " reason=LOGIN_FAILED",
            "event=LOGIN_FAILED result=FAILED actor=anonymous role=- shop=- target=- reason=LOGIN_FAILED",
            "event=LOGIN_FAILED result=FAILED actor=anonymous role=- shop=- target=admin:" + adminId + " reason=LOGIN_FAILED",
            "event=LOGIN_FAILED result=FAILED actor=anonymous role=- shop=- target=- reason=LOGIN_FAILED");
        assertThat(String.join("\n", lines())).doesNotContain(WRONG, suffix);
    }

    @Test
    @DisplayName("LOGIN_FAILED reason: 비밀번호가 맞은 정지 정비소는 SHOP_SUSPENDED, 비활성 정비사는 ACCOUNT_INACTIVE (정지가 먼저)")
    void loginFailedSuspendedAndInactive() throws Exception {
        jdbc.update("UPDATE staff SET active = FALSE WHERE id = ?", mechA);
        login("/api/auth/login", "am_" + suffix, PASSWORD, 403);
        jdbc.update("UPDATE shop SET status = 'SUSPENDED' WHERE id = ?", shopA);
        login("/api/auth/login", "am_" + suffix, PASSWORD, 403);

        assertThat(lines()).containsExactly(
            "event=LOGIN_FAILED result=FAILED actor=anonymous role=- shop=- target=staff:" + mechA + " reason=ACCOUNT_INACTIVE",
            "event=LOGIN_FAILED result=FAILED actor=anonymous role=- shop=- target=staff:" + mechA + " reason=SHOP_SUSPENDED");
    }

    // ---------------------------------------------------------------- 상태 확인·거부

    @Test
    @DisplayName("STATUS_BLOCKED: 비활성·정지·행 없음(401)만 남고, 임시 비밀번호 403은 남기지 않는다 (ⓒ, ⑥)")
    void statusBlocked() throws Exception {
        jdbc.update("UPDATE staff SET active = FALSE WHERE id = ?", mechA);
        call(get("/api/staff/assignees"), token(mechA, shopA, "MECHANIC"), 403);
        call(get("/api/staff/assignees"), token(999_999_999L, shopA, "MECHANIC"), 401);
        jdbc.update("UPDATE staff SET password_change_required = TRUE WHERE id = ?", mechB);
        call(get("/api/staff/assignees"), token(mechB, shopA, "MECHANIC"), 403);
        jdbc.update("UPDATE shop SET status = 'SUSPENDED' WHERE id = ?", shopA);
        call(get("/api/staff/assignees"), token(ownerA, shopA, "OWNER"), 403);

        assertThat(lines()).containsExactly(
            "event=STATUS_BLOCKED result=DENIED actor=staff:" + mechA + " role=MECHANIC shop=" + shopA + " target=- reason=ACCOUNT_INACTIVE",
            "event=STATUS_BLOCKED result=DENIED actor=staff:999999999 role=MECHANIC shop=" + shopA + " target=- reason=AUTH_REQUIRED",
            "event=STATUS_BLOCKED result=DENIED actor=staff:" + ownerA + " role=OWNER shop=" + shopA + " target=- reason=SHOP_SUSPENDED");
    }

    @Test
    @DisplayName("ACCESS_DENIED: 역할·경로 거부(정비사의 사장 API, 서비스 관리자의 정비소 API)는 남고, 토큰 없음 401은 남지 않는다 (ⓗ)")
    void accessDenied() throws Exception {
        call(get("/api/staff"), token(mechA, shopA, "MECHANIC"), 403);
        call(get("/api/staff/assignees"), "Bearer " + TestJwts.sign(secret, TestJwts.admin(adminId, later)), 403);
        call(get("/api/staff/assignees"), null, 401);

        assertThat(lines()).containsExactly(
            "event=ACCESS_DENIED result=DENIED actor=staff:" + mechA + " role=MECHANIC shop=" + shopA + " target=- reason=FORBIDDEN",
            "event=ACCESS_DENIED result=DENIED actor=admin:" + adminId + " role=ADMIN shop=- target=- reason=FORBIDDEN");
    }

    @Test
    @DisplayName("만료된 토큰의 401은 감사 줄을 만들지 않는다 (ⓗ, 계약 ⑥)")
    void expiredTokenLeavesNoLine() throws Exception {
        String expired = "Bearer " + TestJwts.sign(secret, TestJwts.staff(mechA, shopA, "MECHANIC", Instant.now().minusSeconds(3_600)));
        call(get("/api/staff/assignees"), expired, 401);

        assertThat(lines()).isEmpty();
    }

    // ---------------------------------------------------------------- 정비소 안의 쓰기

    @Test
    @DisplayName("PASSWORD_CHANGED(24)·STAFF_CREATED(26)·PASSWORD_RESET(51)·STAFF_DEACTIVATED(50): 사장이 한 일이 target과 함께 남는다")
    void staffWrites() throws Exception {
        String owner = token(ownerA, shopA, "OWNER");
        call(post("/api/me/password").contentType(MediaType.APPLICATION_JSON)
            .content("{\"currentPassword\":\"" + PASSWORD + "\",\"newPassword\":\"" + NEW_PASSWORD + "\"}"), owner, 200);
        String created = call(post("/api/staff").contentType(MediaType.APPLICATION_JSON)
            .content("{\"loginId\":\"nm_" + suffix + "\",\"name\":\"새정비사\",\"temporaryPassword\":\"" + TEMP + "\"}"), owner, 200);
        long newId = ((Number) JsonPath.read(created, "$.data.staffId")).longValue();
        call(post("/api/staff/" + newId + "/password-reset").contentType(MediaType.APPLICATION_JSON)
            .content("{\"temporaryPassword\":\"" + TEMP + "\"}"), owner, 200);
        call(post("/api/staff/" + newId + "/deactivate"), owner, 200);

        String actor = "actor=staff:" + ownerA + " role=OWNER shop=" + shopA;
        assertThat(lines()).containsExactly(
            "event=PASSWORD_CHANGED result=OK " + actor + " target=staff:" + ownerA + " reason=-",
            "event=STAFF_CREATED result=OK " + actor + " target=staff:" + newId + " reason=-",
            "event=PASSWORD_RESET result=OK " + actor + " target=staff:" + newId + " reason=-",
            "event=STAFF_DEACTIVATED result=OK " + actor + " target=staff:" + newId + " reason=-");
    }

    @Test
    @DisplayName("실패한 쓰기(409)는 OK 줄이 없다: 아이디 중복의 STAFF_CREATED, 이미 비활성인 계정의 STAFF_DEACTIVATED (커밋 뒤 시점 자체는 AuditLogTest)")
    void failedWritesLeaveNoOkLine() throws Exception {
        String owner = token(ownerA, shopA, "OWNER");
        call(post("/api/staff").contentType(MediaType.APPLICATION_JSON)
            .content("{\"loginId\":\"am_" + suffix + "\",\"name\":\"중복\",\"temporaryPassword\":\"" + TEMP + "\"}"), owner, 409);
        jdbc.update("UPDATE staff SET active = FALSE WHERE id = ?", mechB);
        call(post("/api/staff/" + mechB + "/deactivate"), owner, 409);

        assertThat(lines()).isEmpty();
    }

    @Test
    @DisplayName("TERMS_AGREED(52): 새로 기록했을 때 한 번만 남고, 두 번 눌러 기존 기록을 돌려준 호출은 남지 않는다")
    void termsAgreed() throws Exception {
        long shopC = insertShop("감사C" + suffix);
        TestShopProfile.complete(jdbc, shopC); // 동의 뒤 5번 단계(P2-E1)로 넘어가 두 번째 52가 막히지 않게 — 이 시험은 52의 멱등만 본다
        long ownerC = insertStaff(shopC, "co_" + suffix, "최사장", "OWNER");
        String body = "{\"termsVersion\":\"" + TestTermsAgreement.CURRENT_VERSION + "\"}";
        call(post("/api/me/terms-agreement").contentType(MediaType.APPLICATION_JSON).content(body), token(ownerC, shopC, "OWNER"), 200);
        call(post("/api/me/terms-agreement").contentType(MediaType.APPLICATION_JSON).content(body), token(ownerC, shopC, "OWNER"), 200);

        assertThat(lines()).containsExactly(
            "event=TERMS_AGREED result=OK actor=staff:" + ownerC + " role=OWNER shop=" + shopC + " target=shop:" + shopC + " reason=-");
    }

    @Test
    @DisplayName("CUSTOMER_DELETED(45)·CUSTOMER_ANONYMIZED(49): 사장이 한 일이 target=customer:{id}로 남는다")
    void customerWrites() throws Exception {
        String owner = token(ownerA, shopA, "OWNER");
        long toDelete = insertCustomer(shopA, "삭제고객", "010-0000-0001", LocalDateTime.now());
        long toAnonymize = insertCustomer(shopA, "익명화고객", "010-0000-0002", LocalDateTime.now().minusYears(6));
        call(delete("/api/customers/" + toDelete), owner, 200);
        call(post("/api/customers/" + toAnonymize + "/anonymize"), owner, 200);

        String actor = "actor=staff:" + ownerA + " role=OWNER shop=" + shopA;
        assertThat(lines()).containsExactly(
            "event=CUSTOMER_DELETED result=OK " + actor + " target=customer:" + toDelete + " reason=-",
            "event=CUSTOMER_ANONYMIZED result=OK " + actor + " target=customer:" + toAnonymize + " reason=-");
    }

    // ---------------------------------------------------------------- 서비스 관리자의 쓰기

    @Test
    @DisplayName("SHOP_CREATED(32)·SHOP_SUSPENDED(33)·SHOP_RESUMED(34)·PASSWORD_RESET(35)·SHOP_UPDATED(54): actor는 admin, shop -, target은 shop·사장 계정")
    void adminWrites() throws Exception {
        String admin = "Bearer " + TestJwts.sign(secret, TestJwts.admin(adminId, later));
        String opened = call(post("/api/admin/shops").contentType(MediaType.APPLICATION_JSON).content(
            "{\"name\":\"개설" + suffix + "\",\"phone\":\"02-123-4567\",\"brn\":\"" + com.wanted.chagok.domain.shop.TestBrns.unique() + "\",\"shopAddress\":\"서울\","
                + "\"owner\":{\"loginId\":\"so_" + suffix + "\",\"name\":\"새사장\",\"temporaryPassword\":\"" + TEMP + "\"}}"), admin, 200);
        long shopId = ((Number) JsonPath.read(opened, "$.data.shopId")).longValue();
        long ownerId = ((Number) JsonPath.read(opened, "$.data.ownerStaffId")).longValue();
        call(post("/api/admin/shops/" + shopId + "/suspend"), admin, 200);
        call(post("/api/admin/shops/" + shopId + "/suspend"), admin, 409);
        call(post("/api/admin/shops/" + shopId + "/resume"), admin, 200);
        call(post("/api/admin/shops/" + shopId + "/owner-password-reset").contentType(MediaType.APPLICATION_JSON)
            .content("{\"temporaryPassword\":\"" + TEMP + "\"}"), admin, 200);
        call(patch("/api/admin/shops/" + shopId).contentType(MediaType.APPLICATION_JSON).content(
            "{\"name\":\"수정" + suffix + "\",\"phone\":\"02-765-4321\",\"brn\":\"" + com.wanted.chagok.domain.shop.TestBrns.unique() + "\",\"shopAddress\":\"부산\",\"version\":0}"), admin, 200);

        String actor = "actor=admin:" + adminId + " role=ADMIN shop=-";
        assertThat(lines()).containsExactly(
            "event=SHOP_CREATED result=OK " + actor + " target=shop:" + shopId + " reason=-",
            "event=SHOP_SUSPENDED result=OK " + actor + " target=shop:" + shopId + " reason=-",
            "event=SHOP_RESUMED result=OK " + actor + " target=shop:" + shopId + " reason=-",
            "event=PASSWORD_RESET result=OK " + actor + " target=staff:" + ownerId + " reason=-",
            "event=SHOP_UPDATED result=OK " + actor + " target=shop:" + shopId + " reason=-");
    }

    // ---------------------------------------------------------------- 민감한 값

    @Test
    @DisplayName("어느 줄에도 비밀번호·토큰·loginId·이름·연락처·IP가 없고, 모든 줄이 일곱 칸 한 줄이다 (④·⑩)")
    void noSensitiveValuesAnywhere() throws Exception {
        String owner = token(ownerA, shopA, "OWNER");
        login("/api/auth/login", "ao_" + suffix, WRONG, 401);
        login("/api/auth/login", "ao_" + suffix, PASSWORD, 200);
        call(post("/api/me/password").contentType(MediaType.APPLICATION_JSON)
            .content("{\"currentPassword\":\"" + PASSWORD + "\",\"newPassword\":\"" + NEW_PASSWORD + "\"}"), owner, 200);
        call(post("/api/staff").contentType(MediaType.APPLICATION_JSON)
            .content("{\"loginId\":\"nq_" + suffix + "\",\"name\":\"비밀정비사\",\"temporaryPassword\":\"" + TEMP + "\"}"), owner, 200);
        call(get("/api/staff"), token(mechA, shopA, "MECHANIC"), 403);

        assertThat(lines()).isNotEmpty().allSatisfy(line -> assertThat(LINE.matcher(line).matches()).as(line).isTrue());
        String all = String.join("\n", lines());
        assertThat(all).doesNotContain(WRONG, TEMP, NEW_PASSWORD, "Bearer", "eyJ", suffix, "박사장", "김정비",
            "비밀정비사", "010-", "10.9.8.", "127.0.0.1");
    }

    // ---------------------------------------------------------------- 도우미

    private List<String> lines() {
        return appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    private String token(long staffId, long shopId, String role) {
        return "Bearer " + TestJwts.sign(secret, TestJwts.staff(staffId, shopId, role, later));
    }

    private void login(String path, String loginId, String password, int expectedStatus) throws Exception {
        call(post(path).contentType(MediaType.APPLICATION_JSON)
            .content("{\"loginId\":\"" + loginId + "\",\"password\":\"" + password + "\"}"), null, expectedStatus);
    }

    /** 요청 하나를 보내고 응답 본문을 돌려준다. 요청마다 접속 주소를 새로 준다(로그인 시도 제한의 IP 기록이 섞이지 않게). */
    private String call(MockHttpServletRequestBuilder request, String authorization, int expectedStatus) throws Exception {
        String address = "10.9.8." + (ipCounter++ % 250 + 1);
        request.with(r -> {
            r.setRemoteAddr(address);
            return r;
        });
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        return mvc.perform(request).andExpect(status().is(expectedStatus)).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private long insertShop(String name) {
        return insertReturningId("INSERT INTO shop (name, phone, created_at) VALUES (?, ?, ?)", name, "02-000-0000", LocalDateTime.now());
    }

    private long insertStaff(long shop, String loginId, String name, String role) {
        return insertReturningId("INSERT INTO staff (shop_id, login_id, password_hash, name, role, created_at) VALUES (?, ?, ?, ?, ?, ?)",
            shop, loginId, passwordEncoder.encode(PASSWORD), name, role, LocalDateTime.now());
    }

    private long insertCustomer(long shop, String name, String phone, LocalDateTime createdAt) {
        return insertReturningId("INSERT INTO customer (shop_id, name, phone, consent, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?)",
            shop, name, phone, false, createdAt, createdAt);
    }

    /**
     * INSERT가 만든 키를 같은 문장에서 받는다(BE1-3). 이 시험은 트랜잭션 밖이라 {@code JdbcTemplate} 호출마다 풀에서 다른 연결을 빌릴 수 있어,
     * 따로 부른 {@code SELECT LAST_INSERT_ID()}는 다른 연결의 값을 돌려줄 수 있다({@code TestAccountFixture}와 같은 방식, CodeRabbit 4767051601).
     */
    private long insertReturningId(String sql, Object... args) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            for (int i = 0; i < args.length; i++) {
                ps.setObject(i + 1, args[i]);
            }
            return ps;
        }, keys);
        return Objects.requireNonNull(keys.getKey()).longValue();
    }
}
