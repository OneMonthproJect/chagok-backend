package com.wanted.chagok.domain.account;

import static org.assertj.core.api.Assertions.assertThat;

import com.wanted.chagok.domain.account.dto.LoginRequest;
import com.wanted.chagok.domain.account.service.AuthService;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * 로그인(01·02)이 BCrypt 비교 동안 DB 커넥션을 쥐고 있는지 잰다 (chagok-backend#278 (b), 측정 먼저). 로그인 한 번 동안 커넥션이
 * 사용 중이던 시간의 비율을 1ms 간격으로 표본해 센다. 비교(수십~100ms)가 트랜잭션 안이면 비율이 1에 가깝고, 조회만 짧게 쥐면 작다.
 * 클래스에 {@code @Transactional}을 붙이지 않는다(로그인이 자기 트랜잭션을 열어야 한다). 빈 MySQL이 필요하다({@code ./gradlew dbTest}, CI db-test).
 */
@Tag("db")
@SpringBootTest
class LoginConnectionHoldDbTest {

    @Autowired
    private AuthService authService;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PasswordEncoder encoder;

    private long shop;
    private String loginId;

    @BeforeEach
    void data() {
        jdbc.update("INSERT INTO shop (name, phone, status, created_at) VALUES ('로그인커넥션시험', '02-900-0278', 'ACTIVE', NOW())");
        shop = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        loginId = "conn_" + shop;
        jdbc.update("INSERT INTO staff (shop_id, login_id, password_hash, name, role, password_change_required, created_at) "
            + "VALUES (?, ?, ?, '사장', 'OWNER', FALSE, NOW())", shop, loginId, encoder.encode("Passw0rd!#1"));
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM staff WHERE shop_id = ?", shop);
        jdbc.update("DELETE FROM shop WHERE id = ?", shop);
    }

    @Test
    @DisplayName("로그인 한 번 동안 DB 커넥션이 사용 중인 시간은 전체의 절반 미만이다 (BCrypt 비교를 커넥션을 쥔 채 하지 않는다)")
    void connectionIsNotHeldDuringPasswordCompare() throws Exception {
        HikariPoolMXBean pool = dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean();
        LoginRequest request = new LoginRequest(loginId, "Passw0rd!#1");
        authService.login(request, "10.0.0.1"); // 예열(클래스 로딩·커넥션 준비)

        // 유휴 기준선: 로그인을 하지 않을 때도 쓰이는 커넥션(다른 시험·배경 작업이 쥔 것)이 있으면 그만큼 뺀다
        Thread.sleep(300);
        int baseline = pool.getActiveConnections();

        AtomicBoolean running = new AtomicBoolean(true);
        AtomicLong samples = new AtomicLong();
        AtomicLong busy = new AtomicLong();
        Thread sampler = new Thread(() -> {
            while (running.get()) {
                samples.incrementAndGet();
                if (pool.getActiveConnections() > baseline) {
                    busy.incrementAndGet();
                }
                try {
                    Thread.sleep(1);
                } catch (InterruptedException e) {
                    return;
                }
            }
        });
        sampler.start();
        long start = System.nanoTime();
        authService.login(request, "10.0.0.2");
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        running.set(false);
        sampler.join();

        double ratio = (double) busy.get() / Math.max(1, samples.get());
        String measured = "유휴 기준선 " + baseline + ", 로그인 " + elapsedMs + "ms, 표본 " + samples.get() + "개 중 커넥션 사용 중 " + busy.get() + "개 (비율 " + ratio + ")";
        assertThat(elapsedMs).as("BCrypt 비교가 실제로 일어났는지(너무 빠르면 측정 불가): " + measured).isGreaterThan(30);
        assertThat(ratio).as(measured).isLessThan(0.5);
    }
}
