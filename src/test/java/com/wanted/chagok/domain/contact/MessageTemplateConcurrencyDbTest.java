package com.wanted.chagok.domain.contact;

import static org.assertj.core.api.Assertions.assertThat;

import com.wanted.chagok.domain.contact.service.MessageTemplateService;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * API 63 문자 템플릿 저장을 같은 정비소에서 두 요청이 동시에 보낼 때 (P2-A2, chagok-docs#323 계약 ⑧).
 * 두 스레드를 같은 순간에 시작하지만 실행 순서는 보장되지 않는다. 차례로 실행돼도 같은 결과가 나와 통과하고, 겹치면
 * UNIQUE(정비소, 유형) 위반이 500이 아니라 409 {@code CONCURRENT_MODIFICATION}으로 바뀌는 것(첫 저장)과
 * {@code @Version}이 늦은 쪽을 막는 것(수정)을 증명한다.
 *
 * <p>스레드마다 별도 트랜잭션이어야 하므로 클래스에 {@code @Transactional}을 붙이지 않고, 넣은 행은 {@code @AfterEach}에서 지운다.
 * 빈 MySQL이 필요하다({@code ./gradlew dbTest}).
 */
@Tag("db")
@SpringBootTest
class MessageTemplateConcurrencyDbTest {

    private static final String BODY_A = "{차량목록} 첫째 요청";
    private static final String BODY_B = "{차량목록} 둘째 요청";

    @Autowired
    private MessageTemplateService service;

    @Autowired
    private JdbcTemplate jdbc;

    private long shop;
    private long owner;

    @BeforeEach
    void data() {
        jdbc.update("INSERT INTO shop (name, phone, status, created_at) VALUES ('템플릿동시저장시험', '02-900-0207', 'ACTIVE', NOW())");
        shop = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        jdbc.update("INSERT INTO staff (shop_id, login_id, password_hash, name, role, created_at) "
            + "VALUES (?, 'tpl-race-owner', 'x', '박사장', 'OWNER', NOW())", shop);
        owner = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM message_template WHERE shop_id = ?", shop);
        jdbc.update("DELETE FROM staff WHERE shop_id = ?", shop);
        jdbc.update("DELETE FROM shop WHERE id = ?", shop);
    }

    @Test
    @DisplayName("첫 저장 두 건(version 0)이 동시에 오면 한 건만 저장되고 다른 쪽은 409 CONCURRENT_MODIFICATION(서버 오류 아님)")
    void firstSaveRace_oneSavedOtherConflicts() throws Exception {
        List<Throwable> results = runTogether(
            () -> service.save(shop, owner, "CYCLE", BODY_A, 0),
            () -> service.save(shop, owner, "CYCLE", BODY_B, 0));

        assertThat(results.stream().filter(t -> t == null)).hasSize(1);
        Throwable failed = results.stream().filter(t -> t != null).findFirst().orElseThrow();
        assertThat(failed).isInstanceOfSatisfying(BusinessException.class,
            e -> assertThat(e.code()).isEqualTo(ErrorCode.CONCURRENT_MODIFICATION));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM message_template WHERE shop_id = ? AND type = 'CYCLE'", Long.class, shop))
            .isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT version FROM message_template WHERE shop_id = ?", Integer.class, shop)).isZero();
    }

    @Test
    @DisplayName("같은 version으로 두 건이 동시에 고치면 한 건만 반영되고 다른 쪽은 409로 바뀔 예외다(번호는 1)")
    void updateRace_oneAppliedOtherRejected() throws Exception {
        service.save(shop, owner, "CYCLE", "{차량목록} 처음", 0); // version 0 행

        List<Throwable> results = runTogether(
            () -> service.save(shop, owner, "CYCLE", BODY_A, 0),
            () -> service.save(shop, owner, "CYCLE", BODY_B, 0));

        assertThat(results.stream().filter(t -> t == null)).hasSize(1);
        Throwable failed = results.stream().filter(t -> t != null).findFirst().orElseThrow();
        // 먼저 커밋된 쪽을 읽은 뒤면 requireVersion이 409로, 읽은 뒤 저장 사이에 겹치면 @Version의 낙관적 잠금 실패(핸들러가 409로 바꿈)
        if (failed instanceof BusinessException e) {
            assertThat(e.code()).isEqualTo(ErrorCode.CONCURRENT_MODIFICATION);
        } else {
            assertThat(failed).isInstanceOf(OptimisticLockingFailureException.class);
        }
        assertThat(jdbc.queryForObject("SELECT version FROM message_template WHERE shop_id = ?", Integer.class, shop)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT body FROM message_template WHERE shop_id = ?", String.class, shop))
            .isIn(BODY_A, BODY_B);
    }

    /** 두 호출을 같은 순간에 시작한다. 각 결과는 성공이면 null, 실패면 던져진 예외. */
    private static List<Throwable> runTogether(Runnable first, Runnable second) throws Exception {
        CyclicBarrier start = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Throwable>> futures = new ArrayList<>();
            for (Runnable call : List.of(first, second)) {
                Callable<Throwable> task = () -> {
                    start.await(10, TimeUnit.SECONDS);
                    try {
                        call.run();
                        return null;
                    } catch (Throwable t) {
                        return t;
                    }
                };
                futures.add(pool.submit(task));
            }
            List<Throwable> results = new ArrayList<>();
            for (Future<Throwable> f : futures) {
                results.add(f.get(30, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }
}
