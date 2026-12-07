package com.wanted.chagok.domain.account;

import static org.assertj.core.api.Assertions.assertThat;

import com.wanted.chagok.domain.account.dto.TermsAgreementRequest;
import com.wanted.chagok.domain.account.dto.TermsAgreementResponse;
import com.wanted.chagok.domain.account.service.AccountService;
import com.wanted.chagok.domain.account.service.TermsPolicy;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.auth.StaffRole;
import java.time.LocalDateTime;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * API 52 약관 동의가 같은 정비소의 동시 요청에서도 기록 하나·모두 200인지 본다 (chagok-backend#277, 08 52 "두 번 눌러도 기록 하나").
 * 스레드마다 별도 트랜잭션이어야 하므로 클래스에 {@code @Transactional}을 붙이지 않고 넣은 행은 직접 지운다. 빈 MySQL이 필요하다
 * ({@code ./gradlew dbTest}, CI db-test).
 */
@Tag("db")
@SpringBootTest
class TermsAgreementConcurrencyDbTest {

    @Autowired
    private AccountService accountService;

    @Autowired
    private TermsPolicy termsPolicy;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate tx;

    private long shop;
    private long owner;

    @BeforeEach
    void data() {
        jdbc.update("INSERT INTO shop (name, phone, status, created_at) VALUES ('약관동시시험', '02-900-0277', 'ACTIVE', NOW())");
        shop = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        jdbc.update("INSERT INTO staff (shop_id, login_id, password_hash, name, role, password_change_required, created_at) "
            + "VALUES (?, ?, 'x', '사장', 'OWNER', FALSE, NOW())", shop, "terms_owner_" + shop);
        owner = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM terms_agreement WHERE shop_id = ?", shop);
        jdbc.update("DELETE FROM staff WHERE shop_id = ?", shop);
        jdbc.update("DELETE FROM shop WHERE id = ?", shop);
    }

    private TermsAgreementResponse agree() {
        return accountService.agreeTerms(new LoginStaff(owner, shop, StaffRole.OWNER),
            new TermsAgreementRequest(termsPolicy.currentVersion()));
    }

    private long rows() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM terms_agreement WHERE shop_id = ?", Long.class, shop);
    }

    @Test
    @DisplayName("다른 요청이 같은 동의를 아직 커밋하지 않았을 때 두 요청이 겹치면, 둘 다 200으로 그 기록을 돌려주고 기록은 하나다 — 행을 쥔 채 대기시킨 뒤 풀어 반드시 겹친다")
    void twoRequestsBlockedBehindUncommittedAgreement() throws Exception {
        LocalDateTime firstAt = LocalDateTime.of(2026, 12, 1, 9, 0, 0);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Object>> futures = new ArrayList<>();
            tx.executeWithoutResult(status -> {
                // 먼저 온 요청이 아직 커밋하지 않은 기록
                jdbc.update("INSERT INTO terms_agreement (shop_id, staff_id, terms_version, accepted_at, created_at) VALUES (?, ?, ?, ?, ?)",
                    shop, owner, termsPolicy.currentVersion(), firstAt, firstAt);
                for (int i = 0; i < 2; i++) {
                    Callable<Object> call = () -> {
                        try {
                            return agree();
                        } catch (Throwable t) {
                            return t;
                        }
                    };
                    futures.add(pool.submit(call));
                }
                try {
                    Thread.sleep(1000); // 두 요청이 조회(없음)를 지나 삽입에서 기다리는 동안 쥐고 있는다
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            for (Future<Object> f : futures) {
                Object result = f.get(30, TimeUnit.SECONDS);
                assertThat(result).isInstanceOf(TermsAgreementResponse.class);
                assertThat(((TermsAgreementResponse) result).acceptedAt()).isEqualTo(firstAt); // 첫 기록의 시각
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(rows()).isEqualTo(1L);
    }

    @Test
    @DisplayName("같은 정비소의 동의 두 요청을 같은 순간 보내도 둘 다 성공하고 기록은 하나다")
    void twoSimultaneousRequests() throws Exception {
        CyclicBarrier start = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                Callable<Object> call = () -> {
                    start.await(10, TimeUnit.SECONDS);
                    try {
                        return agree();
                    } catch (Throwable t) {
                        return t;
                    }
                };
                futures.add(pool.submit(call));
            }
            for (Future<Object> f : futures) {
                assertThat(f.get(30, TimeUnit.SECONDS)).isInstanceOf(TermsAgreementResponse.class);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(rows()).isEqualTo(1L);
    }
}
