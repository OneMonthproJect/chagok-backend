package com.wanted.chagok.domain.shop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.wanted.chagok.domain.shop.api.WeekdayHoursInput;
import com.wanted.chagok.domain.shop.dto.ShopProfileRequest;
import com.wanted.chagok.domain.shop.dto.ShopProfileSaveResponse;
import com.wanted.chagok.domain.shop.service.ShopHoursService;
import com.wanted.chagok.domain.shop.service.ShopProfileService;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.auth.StaffRole;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import java.time.DayOfWeek;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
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
 * P2-E1 68·70이 겹칠 때를 실제 MySQL 트랜잭션 둘로 본다(#249 dyk816·softy20 리뷰 — {@code ShopProfileDbTest}는 한 트랜잭션·한 스레드라
 * 잠금·재조회 분기를 지나지 않음). 다른 트랜잭션이 70을 끝내고 커밋 직전에 멈춘 동안 68(또는 두 번째 70)을 보내, 정비소 행 잠금에서 기다렸다가
 * 커밋된 값을 보고 판정하는지 확인한다. 동시 트랜잭션이 필요해 롤백으로 감싸지 않고, 만든 행은 {@code @AfterEach}에서 지운다.
 */
@Tag("db")
@SpringBootTest
class ShopProfileConcurrencyDbTest {

    private static final List<WeekdayHoursInput> WEEKDAYS = Arrays.stream(DayOfWeek.values())
        .map(d -> new WeekdayHoursInput(d.name(), false, "09:00", "18:00", null, null)).toList();

    @Autowired
    private ShopProfileService profileService;

    @Autowired
    private ShopHoursService hoursService;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager txManager;

    private long shopId;
    private String brn;
    private final ExecutorService pool = Executors.newFixedThreadPool(2);

    @BeforeEach
    void data() {
        brn = TestBrns.unique(); // 커밋하는 시험이라 다른 시험이 남긴 정비소와 겹치지 않게(D-104)
        // 기본 정보 다섯 칸은 채웠고 운영시간만 없는 정비소(완료 전, version 0)
        jdbc.update("""
            INSERT INTO shop (name, phone, brn, shop_address, owner_name, owner_phone, created_at)
            VALUES (?, '02-000-0000', ?, '서울 중구', '김대표', '010-0000-0000', NOW())
            """, "동시시험" + UUID.randomUUID().toString().substring(0, 8), brn);
        shopId = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    @AfterEach
    void cleanup() {
        pool.shutdownNow();
        jdbc.update("DELETE FROM shop_change_log WHERE shop_id = ?", shopId);
        jdbc.update("DELETE FROM shop_business_hours WHERE shop_id = ?", shopId);
        jdbc.update("DELETE FROM shop_closure WHERE shop_id = ?", shopId);
        jdbc.update("DELETE FROM shop WHERE id = ?", shopId);
    }

    /** 다른 트랜잭션에서 70(version 0)을 끝내고 커밋 직전에 멈춘다. {@code release}가 열리면 커밋한다 */
    private Future<?> saveHoursAndHold(CountDownLatch held, CountDownLatch release) {
        TransactionTemplate tx = new TransactionTemplate(txManager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return pool.submit(() -> tx.executeWithoutResult(status -> {
            hoursService.saveHours(shopId, 1L, WEEKDAYS, 0);
            held.countDown();
            try {
                release.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }));
    }

    private ShopProfileRequest profileRequest() {
        // 사업자등록번호는 그대로(하이픈만 다름) — 외부 상태조회를 부르지 않는다
        return new ShopProfileRequest("차곡정비", "02-000-0000", "김대표", "010-0000-0000", TestBrns.hyphenated(brn), "서울 중구", 0);
    }

    @Test
    @DisplayName("68∥70: 70이 커밋 전이면 68은 정비소 행 잠금에서 기다리고, 커밋 뒤 둘 다 성공 — 68은 완료(true)·today 있음·version 각각 +1")
    void profileWaitsForHoursAndSeesCommit() throws Exception {
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<?> hours = saveHoursAndHold(held, release);
        assertThat(held.await(20, TimeUnit.SECONDS)).isTrue();

        Future<ShopProfileSaveResponse> profile = pool.submit(
            () -> profileService.update(new LoginStaff(1L, shopId, StaffRole.OWNER), profileRequest()));
        Thread.sleep(1_000);
        assertThat(profile.isDone()).as("70이 정비소 행을 잡고 있는 동안 68은 기다린다").isFalse();

        release.countDown();
        hours.get(20, TimeUnit.SECONDS);
        ShopProfileSaveResponse saved = profile.get(20, TimeUnit.SECONDS);

        assertThat(saved.profileCompleted()).isTrue();
        assertThat(saved.missingFields()).isEmpty();
        assertThat(saved.today()).as("잠근 뒤 70이 커밋한 운영시간으로 오늘을 계산한다(READ COMMITTED)").isNotNull();
        assertThat(saved.version()).isEqualTo(1);
        Map<String, Object> row = jdbc.queryForMap(
            "SELECT profile_version, hours_version, profile_completed_at, hours_effective_from FROM shop WHERE id = ?", shopId);
        assertThat(((Number) row.get("profile_version")).intValue()).isEqualTo(1);
        assertThat(((Number) row.get("hours_version")).intValue()).isEqualTo(1);
        assertThat(row.get("profile_completed_at")).isNotNull();
        assertThat(row.get("hours_effective_from")).isNotNull();
    }

    @Test
    @DisplayName("70∥70: 같은 version 0으로 두 번이면 먼저 커밋한 쪽만 성공하고 늦은 쪽은 잠금 뒤 409 CONCURRENT_MODIFICATION")
    void secondHoursSaveIsConflict() throws Exception {
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<?> first = saveHoursAndHold(held, release);
        assertThat(held.await(20, TimeUnit.SECONDS)).isTrue();

        Future<?> second = pool.submit(() -> hoursService.saveHours(shopId, 1L, WEEKDAYS, 0));
        Thread.sleep(1_000);
        assertThat(second.isDone()).as("먼저 저장한 쪽이 커밋할 때까지 기다린다").isFalse();

        release.countDown();
        first.get(20, TimeUnit.SECONDS);
        assertThatThrownBy(() -> second.get(20, TimeUnit.SECONDS))
            .isInstanceOf(ExecutionException.class)
            .cause()
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.CONCURRENT_MODIFICATION));
        assertThat(jdbc.queryForObject("SELECT hours_version FROM shop WHERE id = ?", Integer.class, shopId)).isEqualTo(1);
    }
}
