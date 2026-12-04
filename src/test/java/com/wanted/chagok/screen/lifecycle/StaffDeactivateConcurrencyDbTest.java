package com.wanted.chagok.screen.lifecycle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.wanted.chagok.domain.account.api.StaffReader;
import com.wanted.chagok.domain.account.repository.StaffRepository;
import com.wanted.chagok.global.auth.TestAccountFixture;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.global.auth.TestJwts;
import com.wanted.chagok.global.config.ClockConfig;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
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
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import javax.sql.DataSource;

/**
 * 정비사 비활성화(API 50)와 그 정비사를 담당으로 한 예약 등록(16)이 동시에 올 때 K10이 깨지지 않는지 본다 (chagok-backend#152 형상관리 조건,
 * D-88). 판정과 쓰기 사이에 새 담당 예약이 생기면 "비활성 정비사 + 담당 유효 예약"이 남는다. 둘 다 같은 직원 행을 잠그고 예약 쪽은 잠근 뒤 활성
 * 여부를 다시 보므로, 어느 순서로 끝나도 그 상태는 없어야 한다. 요청 스레드가 따로 커밋해야 해서 롤백하지 않고 {@code @AfterEach}에서 지운다.
 */
@Tag("db")
@SpringBootTest
@AutoConfigureMockMvc
class StaffDeactivateConcurrencyDbTest {

    private static final int ROUNDS = 8;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private StaffReader staffReader;

    @Autowired
    private StaffRepository staffRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private DataSource dataSource;

    @Value("${chagok.jwt.secret}")
    private String secret;

    private final String suffix = UUID.randomUUID().toString().substring(0, 8);
    private final LocalDate today = LocalDate.now(ClockConfig.SEOUL);
    private TestAccountFixture fixture;
    private long customerId;
    private int seq;

    @BeforeEach
    void data() {
        fixture = TestAccountFixture.create(jdbc);
        customerId = insertAndGetId("INSERT INTO customer (shop_id, name, phone, consent, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?)",
            fixture.shopId(), "동시성고객", "010-0000-0000", true, LocalDateTime.now(), LocalDateTime.now());
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM reservation_item WHERE shop_id = ?", fixture.shopId());
        jdbc.update("DELETE FROM reservation WHERE shop_id = ?", fixture.shopId());
        jdbc.update("DELETE FROM vehicle WHERE shop_id = ?", fixture.shopId());
        jdbc.update("DELETE FROM customer_consent_history WHERE shop_id = ?", fixture.shopId()); // customer보다 먼저 (P2-B5 FK)
        jdbc.update("DELETE FROM customer WHERE shop_id = ?", fixture.shopId());
        fixture.delete(jdbc);
    }

    @Test
    @DisplayName("비활성화와 담당 예약 등록이 동시에: 어느 쪽이 이겨도 '비활성 정비사 + 담당 유효 예약'은 남지 않는다")
    void deactivateAndReserveNeverLeaveInactiveWithActiveReservation() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < ROUNDS; round++) {
                long mechanic = insertAndGetId(
                    "INSERT INTO staff (shop_id, login_id, password_hash, name, role, created_at) VALUES (?, ?, ?, ?, ?, ?)",
                    fixture.shopId(), "cm_" + suffix + round, "x", "정비사" + round, "MECHANIC", LocalDateTime.now());
                long vehicle = insertAndGetId(
                    "INSERT INTO vehicle (shop_id, customer_id, plate_number, created_at, updated_at) VALUES (?, ?, ?, ?, ?)",
                    fixture.shopId(), customerId, "CD" + suffix + (++seq), LocalDateTime.now(), LocalDateTime.now());
                CountDownLatch start = new CountDownLatch(1);
                Callable<Integer> deactivate = () -> {
                    start.await();
                    return mvc.perform(post("/api/staff/" + mechanic + "/deactivate").header("Authorization", ownerToken()))
                        .andReturn().getResponse().getStatus();
                };
                Callable<Integer> reserve = () -> {
                    start.await();
                    String body = "{\"vehicleId\":" + vehicle + ",\"reservedAt\":\"" + today.plusDays(2).atTime(10, 0)
                        + "\",\"assigneeId\":" + mechanic + "}";
                    return mvc.perform(post("/api/reservations").header("Authorization", ownerToken())
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                        .andReturn().getResponse().getStatus();
                };
                Future<Integer> d = pool.submit(deactivate);
                Future<Integer> r = pool.submit(reserve);
                start.countDown();
                int deactivated = d.get(30, TimeUnit.SECONDS);
                int reserved = r.get(30, TimeUnit.SECONDS);

                boolean inactive = Boolean.FALSE.equals(jdbc.queryForObject("SELECT active FROM staff WHERE id = ?", Boolean.class, mechanic));
                int activeReservations = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM reservation WHERE assignee_staff_id = ? AND status = 'RESERVED'", Integer.class, mechanic);
                assertThat(inactive && activeReservations > 0)
                    .as("라운드 %d: 비활성 정비사에게 담당 유효 예약이 남음 (50=%d, 16=%d)", round, deactivated, reserved).isFalse();
                // 정확히 한쪽만 이긴다: 50이 200이면 16은 400, 50이 409면 16은 200
                assertThat(List.of(deactivated, reserved)).as("라운드 %d", round)
                    .isIn(List.of(200, 400), List.of(409, 200));
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("결정적: 담당을 일반 조회로 먼저 읽은 뒤 DB의 active가 바뀌어도, 잠금 뒤 활성 확인은 지금의 DB 값을 봐서 400이다(오래된 영속성 컨텍스트 값 방지)")
    void requireActiveAssigneeSeesCommittedDeactivation() {
        long mechanic = insertAndGetId(
            "INSERT INTO staff (shop_id, login_id, password_hash, name, role, created_at) VALUES (?, ?, ?, ?, ?, ?)",
            fixture.shopId(), "sr_" + suffix, "x", "정비사", "MECHANIC", LocalDateTime.now());

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            // 1) 담당 후보 조회처럼 일반 조회로 Staff를 영속성 컨텍스트에 올린다 (이때는 활성)
            assertThat(staffRepository.findByIdAndShopId(mechanic, fixture.shopId()).orElseThrow().isActive()).isTrue();
            // 2) DB의 active가 바뀐다 — 영속성 컨텍스트의 Staff는 이를 모른다 (50이 앞 조회와 잠금 사이에 끝난 경우를 같은 연결에서 재현)
            new JdbcTemplate(dataSource).update("UPDATE staff SET active = FALSE WHERE id = ?", mechanic);
            // 3) 잠금 뒤 재확인은 오래된 엔티티가 아니라 DB의 지금 값을 읽어야 한다
            assertThatThrownBy(() -> staffReader.requireActiveAssignee(fixture.shopId(), mechanic))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_INPUT));
            status.setRollbackOnly(); // 요청이 거절되며 트랜잭션이 rollback-only가 됐으니 정리도 롤백으로 끝낸다
        });
    }

    private String ownerToken() {
        return "Bearer " + TestJwts.sign(secret, TestJwts.staff(fixture.ownerId(), fixture.shopId(), "OWNER", Instant.now().plusSeconds(3_600)));
    }

    /** INSERT와 같은 호출에서 생성 키를 받는다. {@code LAST_INSERT_ID()}는 연결마다 따로라 별도 호출로 읽으면 다른 연결을 만날 수 있다. */
    private long insertAndGetId(String sql, Object... args) {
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
