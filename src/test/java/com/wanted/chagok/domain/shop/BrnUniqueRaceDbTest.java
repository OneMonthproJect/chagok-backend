package com.wanted.chagok.domain.shop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.wanted.chagok.domain.shop.api.ShopInfoRules;
import com.wanted.chagok.domain.shop.api.ShopRegistrar;
import com.wanted.chagok.domain.shop.dto.ShopInfoUpdateRequest;
import com.wanted.chagok.domain.shop.dto.ShopProfileRequest;
import com.wanted.chagok.domain.shop.service.ShopProfileService;
import com.wanted.chagok.domain.shop.service.ShopService;
import com.wanted.chagok.global.TestLockWaits;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.auth.StaffRole;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.global.response.ApiResponse.FieldErrorDetail;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 사업자등록번호 동시 저장(D-107 V11 {@code uk_shop_brn_key}, 08 32·54·68 「동시 요청은 DB UNIQUE가 막아 같은 409 CONFLICT + fieldErrors brn」)을
 * 실제 MySQL 트랜잭션 둘로 본다 (chagok-backend#312 BE2-1). 앱 검사({@code existsByBrn…})만 보는 단위 시험으로는 {@code guard} 경로에 닿지 않는다.
 *
 * <p>방법: 다른 트랜잭션이 같은 새 번호를 다른 정비소에 저장하고 <b>커밋 전에 멈춘다</b>(앞선 요청이 앱 검사를 지나 저장까지 한 상태).
 * 그동안 시험 대상 요청을 보내면 앱 검사는 커밋 안 된 행을 보지 못해 통과하고, 저장 문장이 UNIQUE 잠금 앞에서 기다린다 — 이를
 * {@link TestLockWaits}로 확인한 뒤 앞 트랜잭션을 커밋하면 대상 요청은 1062를 받고 {@code guard}가 409로 바꾼다.
 * {@code guard}의 경고 로그로 앱 검사가 아니라 DB 제약에서 막혔음을 확인한다. 롤백으로 감싸지 않고 만든 행은 {@code @AfterEach}에서 지운다.
 */
@Tag("db")
@SpringBootTest
class BrnUniqueRaceDbTest {

    private static final String GUARD_LOGGER = "com.wanted.chagok.domain.shop.service.BrnDuplicateCheck";

    @Autowired
    private ShopRegistrar shopRegistrar;

    @Autowired
    private ShopService shopService;

    @Autowired
    private ShopProfileService profileService;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager txManager;

    private final String suffix = UUID.randomUUID().toString().substring(0, 8);
    private final ExecutorService pool = Executors.newFixedThreadPool(2);
    private final List<Long> shops = new ArrayList<>();
    private final Map<Long, String> brns = new HashMap<>();
    private final Logger guardLog = ((LoggerContext) LoggerFactory.getILoggerFactory()).getLogger(GUARD_LOGGER);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private long adminId;
    private long holderShop;
    private long targetShop;

    @BeforeEach
    void data() {
        adminId = insert("INSERT INTO platform_admin (login_id, password_hash, name, created_at) VALUES (?, 'x', '관리자', NOW())",
            "brnrace_" + suffix);
        holderShop = insertShop("경합A" + suffix);
        targetShop = insertShop("경합B" + suffix);
        appender.start();
        guardLog.addAppender(appender);
    }

    @AfterEach
    void cleanup() {
        guardLog.detachAppender(appender);
        pool.shutdownNow();
        for (long shop : shops) {
            jdbc.update("DELETE FROM shop_change_log WHERE shop_id = ?", shop);
            jdbc.update("DELETE FROM shop WHERE id = ?", shop);
        }
        jdbc.update("DELETE FROM shop WHERE created_by_admin_id = ?", adminId);
        jdbc.update("DELETE FROM platform_admin WHERE id = ?", adminId);
    }

    /** 다른 트랜잭션에서 {@code holderShop}의 번호를 {@code brn}으로 바꾸고 커밋 전에 멈춘다. {@code release}가 열리면 커밋한다. */
    private Future<?> holdBrn(String brn, CountDownLatch held, CountDownLatch release) {
        TransactionTemplate tx = new TransactionTemplate(txManager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return pool.submit(() -> tx.executeWithoutResult(status -> {
            jdbc.update("UPDATE shop SET brn = ? WHERE id = ?", brn, holderShop);
            held.countDown();
            try {
                release.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }));
    }

    /** 앞 트랜잭션이 번호를 쥔 동안 {@code request}를 보내고, 그 저장 문장이 잠금 대기에 들어간 것을 본 뒤 앞 트랜잭션을 커밋한다. */
    private <T> Future<T> raceAgainstHolder(String brn, String blockedSql, Callable<T> request) throws Exception {
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<?> holder = holdBrn(brn, held, release);
        assertThat(held.await(20, TimeUnit.SECONDS)).isTrue();

        Future<T> target = pool.submit(request);
        TestLockWaits.awaitBlocked(jdbc, blockedSql, 1);
        assertThat(target.isDone()).as("앱 검사를 지나 저장 문장이 UNIQUE 잠금 앞에서 기다린다").isFalse();

        release.countDown();
        holder.get(20, TimeUnit.SECONDS);
        return target;
    }

    private void assertBrnConflictFromDb(Future<?> target, String brn) {
        assertThatThrownBy(() -> target.get(20, TimeUnit.SECONDS))
            .isInstanceOf(ExecutionException.class)
            .cause()
            .isInstanceOfSatisfying(BusinessException.class, e -> {
                assertThat(e.code()).isEqualTo(ErrorCode.CONFLICT);
                assertThat(e.fieldErrors()).containsExactly(new FieldErrorDetail("brn", ShopInfoRules.BRN_TAKEN));
            });
        assertThat(appender.list).extracting(ILoggingEvent::getFormattedMessage)
            .as("앱 검사가 아니라 DB 제약(guard)에서 막혔다")
            .contains("brn unique race: uk_shop_brn_key -> 409 CONFLICT brn")
            .allSatisfy(line -> assertThat(line).doesNotContain(brn));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM shop WHERE brn = ?", Integer.class, brn))
            .as("그 번호는 먼저 커밋한 정비소 하나에만").isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT id FROM shop WHERE brn = ?", Long.class, brn)).isEqualTo(holderShop);
    }

    @Test
    @DisplayName("32∥32: 같은 새 번호로 동시에 개설하면 진 요청은 INSERT에서 uk_shop_brn_key에 걸려 409 CONFLICT brn, 정비소를 만들지 않는다")
    void registerLosesOnDbUnique() throws Exception {
        String brn = TestBrns.unique();

        Future<Long> target = raceAgainstHolder(brn, "insert into shop ",
            () -> shopRegistrar.register("개설" + suffix, "02-0000-0003", TestBrns.hyphenated(brn), "서울", adminId));

        assertBrnConflictFromDb(target, brn);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM shop WHERE created_by_admin_id = ?", Integer.class, adminId)).isZero();
    }

    @Test
    @DisplayName("54∥다른 정비소: 관리자 수정의 flush가 uk_shop_brn_key에 걸리면 409 CONFLICT brn, 대상 정비소 값·version·이력 그대로")
    void adminUpdateLosesOnDbUnique() throws Exception {
        String brn = TestBrns.unique();

        Future<?> target = raceAgainstHolder(brn, "update shop ", () -> shopService.updateInfo(adminId, targetShop,
            new ShopInfoUpdateRequest("경합B" + suffix, "02-000-0000", brn, "서울 중구", 0)));

        assertBrnConflictFromDb(target, brn);
        assertUnchanged(targetShop);
    }

    @Test
    @DisplayName("68∥다른 정비소: 사장 사업장정보 저장의 flush가 uk_shop_brn_key에 걸리면 409 CONFLICT brn, 대상 정비소 값·version·이력 그대로")
    void profileUpdateLosesOnDbUnique() throws Exception {
        String brn = TestBrns.unique();

        Future<?> target = raceAgainstHolder(brn, "update shop ", () -> profileService.update(
            new LoginStaff(1L, targetShop, StaffRole.OWNER),
            new ShopProfileRequest("경합B" + suffix, "02-000-0000", "김대표", "010-0000-0000", brn, "서울 중구", 0)));

        assertBrnConflictFromDb(target, brn);
        assertUnchanged(targetShop);
    }

    private void assertUnchanged(long shop) {
        Map<String, Object> row = jdbc.queryForMap("SELECT brn, profile_version FROM shop WHERE id = ?", shop);
        assertThat(row.get("brn")).isEqualTo(brns.get(shop));
        assertThat(((Number) row.get("profile_version")).intValue()).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM shop_change_log WHERE shop_id = ?", Integer.class, shop)).isZero();
    }

    private long insertShop(String name) {
        String brn = TestBrns.unique();
        long id = insert("""
            INSERT INTO shop (name, phone, brn, shop_address, owner_name, owner_phone, created_at)
            VALUES (?, '02-000-0000', ?, '서울 중구', '김대표', '010-0000-0000', ?)
            """, name, brn, LocalDateTime.now());
        shops.add(id);
        brns.put(id, brn);
        return id;
    }

    /** INSERT에서 생성 키를 바로 받는다(커밋하는 시험이라 {@code LAST_INSERT_ID()}는 다른 연결 값을 받을 수 있음, BE1-3). */
    private long insert(String sql, Object... args) {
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
