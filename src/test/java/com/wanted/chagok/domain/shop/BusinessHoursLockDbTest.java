package com.wanted.chagok.domain.shop;

import static org.assertj.core.api.Assertions.assertThat;

import com.wanted.chagok.domain.shop.api.HoursConflictReason;
import com.wanted.chagok.domain.shop.api.ShopReader;
import com.wanted.chagok.domain.shop.repository.ShopBusinessHoursRepository;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.Optional;
import java.util.UUID;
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
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * P2-E1 16·19의 정비소 공유 잠금과 재확인을 실제 MySQL 트랜잭션 둘로 본다(#252 1차 리뷰 major 2·3). 동시 트랜잭션이 필요해 롤백으로 감싸지 않고,
 * 만든 행은 {@code @AfterEach}에서 지운다. 운영시간은 월~토 09:00~18:00, 일요일 휴무.
 */
@Tag("db")
@SpringBootTest
class BusinessHoursLockDbTest {

    @Autowired
    private ShopReader shopReader;

    @Autowired
    private ShopBusinessHoursRepository hoursRepository;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager txManager;

    @Autowired
    private Clock clock;

    private long shopId;
    private final ExecutorService pool = Executors.newSingleThreadExecutor();

    @BeforeEach
    void data() {
        jdbc.update("INSERT INTO shop (name, phone, created_at) VALUES (?, ?, NOW())", "잠금시험" + UUID.randomUUID().toString().substring(0, 8),
            "02-000-0000");
        shopId = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        for (DayOfWeek day : DayOfWeek.values()) {
            boolean closed = day == DayOfWeek.SUNDAY;
            jdbc.update("""
                INSERT INTO shop_business_hours (shop_id, weekday, closed, open_time, close_time, break_start, break_end, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, NULL, NULL, NOW(), NOW())
                """, shopId, day.name(), closed, closed ? null : "09:00:00", closed ? null : "18:00:00");
        }
    }

    @AfterEach
    void cleanup() {
        pool.shutdownNow();
        jdbc.update("DELETE FROM shop_business_hours WHERE shop_id = ?", shopId);
        jdbc.update("DELETE FROM shop WHERE id = ?", shopId);
    }

    private TransactionTemplate tx(int propagation) {
        TransactionTemplate template = new TransactionTemplate(txManager);
        template.setPropagationBehavior(propagation);
        template.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED); // 16·19와 같다
        return template;
    }

    /** 다른 트랜잭션이 정비소 행을 {@code lockSql}로 잡고 있는 동안 {@code lockHoursForBooking}을 1초 기다려 본다. 잡혔으면 null, 못 잡았으면 예외 */
    private RuntimeException tryLockWhileHeld(String lockSql) throws Exception {
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<?> holder = pool.submit(() -> tx(TransactionDefinition.PROPAGATION_REQUIRES_NEW).executeWithoutResult(status -> {
            jdbc.queryForList(lockSql, shopId);
            held.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }));
        assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();
        RuntimeException[] caught = new RuntimeException[1];
        try {
            tx(TransactionDefinition.PROPAGATION_REQUIRED).executeWithoutResult(status -> {
                jdbc.execute("SET SESSION innodb_lock_wait_timeout = 1");
                try {
                    shopReader.lockHoursForBooking(shopId);
                } catch (RuntimeException e) {
                    caught[0] = e;
                } finally {
                    jdbc.execute("SET SESSION innodb_lock_wait_timeout = DEFAULT");
                    status.setRollbackOnly();
                }
            });
        } finally {
            release.countDown();
            holder.get(10, TimeUnit.SECONDS);
        }
        return caught[0];
    }

    @Test
    @DisplayName("공유 잠금: 70·71처럼 배타 잠금(FOR UPDATE)을 잡은 트랜잭션이 있으면 기다린다(1초 시한 초과)")
    void waitsForExclusive() throws Exception {
        assertThat(tryLockWhileHeld("SELECT id FROM shop WHERE id = ? FOR UPDATE")).isNotNull();
    }

    @Test
    @DisplayName("공유 잠금: 다른 예약(16·19)의 공유 잠금과는 서로 막지 않는다")
    void sharedWithShared() throws Exception {
        assertThat(tryLockWhileHeld("SELECT id FROM shop WHERE id = ? FOR SHARE")).isNull();
    }

    @Test
    @DisplayName("19 재확인: 같은 트랜잭션에 운영시간 엔티티가 올라와 있어도, 다른 트랜잭션이 커밋한 새 종료 시각으로 판정한다(1차 캐시에 가리지 않음)")
    void recheckSeesCommittedHours() {
        LocalDate monday = LocalDate.now(clock).with(TemporalAdjusters.next(DayOfWeek.MONDAY));
        LocalDateTime at = monday.atTime(17, 30);

        Optional<HoursConflictReason> after = tx(TransactionDefinition.PROPAGATION_REQUIRED).execute(status -> {
            hoursRepository.findByShopId(shopId); // 같은 트랜잭션의 다른 코드가 엔티티를 올려 둔 상태
            assertThat(shopReader.findHoursConflict(shopId, at)).isEmpty(); // 1차 검사(잠금 전): 18:00 종료라 안
            // 그사이 70이 월요일 종료를 17:00으로 저장하고 커밋한다(다른 트랜잭션)
            tx(TransactionDefinition.PROPAGATION_REQUIRES_NEW).executeWithoutResult(inner -> jdbc.update(
                "UPDATE shop_business_hours SET close_time = '17:00:00' WHERE shop_id = ? AND weekday = 'MONDAY'", shopId));
            shopReader.lockHoursForBooking(shopId);
            Optional<HoursConflictReason> recheck = shopReader.findHoursConflict(shopId, at);
            status.setRollbackOnly();
            return recheck;
        });

        assertThat(after).contains(HoursConflictReason.OUTSIDE_HOURS);
    }
}
