package com.wanted.chagok.domain.shop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.wanted.chagok.domain.shop.dto.ShopInfoUpdateRequest;
import com.wanted.chagok.domain.shop.service.ShopService;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.global.response.ApiResponse.FieldErrorDetail;
import java.util.UUID;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * D-104 BRN 중복 금지의 DB 보장(V10 {@code uk_shop_brn_key}): 서로 다른 두 정비소가 같은 번호를 동시에 저장하면 앱 검사는 둘 다 통과하고
 * (다른 정비소 행을 잠그지 않음) DB UNIQUE가 늦은 쪽을 1062로 거부한다. 그 위반을 서버가 앱 검사와 같은 409 {@code CONFLICT} + {@code fieldErrors}
 * {@code brn}으로 바꾸는지 실제 MySQL 트랜잭션 둘로 본다(API 54 경로). 앞 트랜잭션이 저장하고 커밋 직전에 멈춘 동안 두 번째를 보내, 두 번째가
 * 앱 검사(커밋된 행만 읽음)를 지나 UNIQUE 잠금에서 기다리다가 앞쪽 커밋 뒤 거부되게 한다. 동시 트랜잭션이 필요해 롤백으로 감싸지 않고,
 * 만든 행은 {@code @AfterEach}에서 지운다.
 */
@Tag("db")
@SpringBootTest
class BrnUniqueConcurrencyDbTest {

    @Autowired
    private ShopService shopService;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager txManager;

    private long shopA;
    private long shopB;
    private String brn;
    private final ExecutorService pool = Executors.newFixedThreadPool(2);

    @BeforeEach
    void data() {
        brn = TestBrns.unique();
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        shopA = insertShop("경합A" + suffix);
        shopB = insertShop("경합B" + suffix);
    }

    private long insertShop(String name) {
        jdbc.update("INSERT INTO shop (name, phone, created_at) VALUES (?, '02-000-0000', NOW())", name);
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    @AfterEach
    void cleanup() {
        pool.shutdownNow();
        for (long shop : new long[] {shopA, shopB}) {
            jdbc.update("DELETE FROM shop_change_log WHERE shop_id = ?", shop);
            jdbc.update("DELETE FROM shop WHERE id = ?", shop);
        }
    }

    private ShopInfoUpdateRequest request(String name) {
        return new ShopInfoUpdateRequest(name, "02-000-0000", brn, "서울 중구", 0);
    }

    @Test
    @DisplayName("54∥54: 두 정비소가 같은 BRN을 동시에 저장하면 먼저 커밋한 쪽만 저장되고, 늦은 쪽은 DB UNIQUE를 지나 409 CONFLICT + fieldErrors brn")
    void sameBrnRaceEndsInConflict() throws Exception {
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        TransactionTemplate tx = new TransactionTemplate(txManager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        Future<?> first = pool.submit(() -> tx.executeWithoutResult(status -> {
            shopService.updateInfo(1L, shopA, request("경합A저장"));
            held.countDown();
            try {
                release.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }));
        assertThat(held.await(20, TimeUnit.SECONDS)).isTrue();

        // 앞 트랜잭션이 커밋 전이라 앱 검사는 이 번호를 못 본다 → 통과하고 UNIQUE 잠금에서 기다린다
        Future<?> second = pool.submit(() -> shopService.updateInfo(1L, shopB, request("경합B저장")));
        Thread.sleep(1_000);
        assertThat(second.isDone()).as("앞쪽이 같은 번호를 커밋하기 전까지 DB UNIQUE 잠금에서 기다린다").isFalse();

        release.countDown();
        first.get(20, TimeUnit.SECONDS);
        assertThatThrownBy(() -> second.get(20, TimeUnit.SECONDS))
            .isInstanceOf(ExecutionException.class)
            .cause()
            .isInstanceOfSatisfying(BusinessException.class, e -> {
                assertThat(e.code()).isEqualTo(ErrorCode.CONFLICT);
                assertThat(e.fieldErrors()).extracting(FieldErrorDetail::field).containsExactly("brn");
            });

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM shop WHERE brn = ?", Integer.class, brn))
            .as("같은 번호는 한 정비소에만 저장된다").isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT brn FROM shop WHERE id = ?", String.class, shopA)).isEqualTo(brn);
        assertThat(jdbc.queryForObject("SELECT brn FROM shop WHERE id = ?", String.class, shopB))
            .as("거부된 쪽은 그대로(롤백)").isEmpty();
    }
}
