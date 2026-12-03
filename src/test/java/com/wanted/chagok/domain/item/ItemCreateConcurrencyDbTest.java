package com.wanted.chagok.domain.item;

import static org.assertj.core.api.Assertions.assertThat;

import com.wanted.chagok.domain.item.dto.ItemCreateRequest;
import com.wanted.chagok.domain.item.service.ItemService;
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
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * API 56 새 항목 추가를 같은 정비소에서 두 요청이 동시에 보낼 때 (P1-보완 03-4, chagok-docs#316 「code 동시 생성 충돌 처리」).
 * 서비스는 그 정비소 항목 행을 잠근 뒤(SELECT … FOR UPDATE) 상한·중복·{@code CUSTOM_n}을 정한다. 두 스레드를 같은 순간에 시작하지만
 * 실행 순서는 보장되지 않는다 — 차례로 실행돼도 같은 결과가 나와 통과하고, 겹치면 잠금이 실제로 막는 것을 증명한다
 * (잠금을 빼면 겹칠 때 같은 code로 UNIQUE 위반 500이나 같은 이름 두 행이 생겨 실패한다).
 *
 * <p>스레드마다 별도 트랜잭션이어야 하므로 클래스에 {@code @Transactional}을 붙이지 않고, 넣은 행은 {@code @AfterEach}에서 지운다.
 * 빈 MySQL이 필요하다({@code ./gradlew dbTest}).
 */
@Tag("db")
@SpringBootTest
class ItemCreateConcurrencyDbTest {

    @Autowired
    private ItemService itemService;

    @Autowired
    private JdbcTemplate jdbc;

    private long shop;

    @BeforeEach
    void data() {
        jdbc.update("INSERT INTO shop (name, phone, status, created_at) VALUES ('항목동시추가시험', '02-900-0056', 'ACTIVE', NOW())");
        shop = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        itemService.createDefaultItems(shop);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM service_item WHERE shop_id = ?", shop);
        jdbc.update("DELETE FROM shop WHERE id = ?", shop);
    }

    @Test
    @DisplayName("다른 이름 두 건을 동시에 추가하면 둘 다 성공하고 CUSTOM_n·순서가 겹치지 않는다")
    void differentNames_bothSucceedWithDistinctCodes() throws Exception {
        List<Throwable> results = runTogether(
            () -> itemService.createItem(shop, new ItemCreateRequest("냉각수", 24, 40_000)),
            () -> itemService.createItem(shop, new ItemCreateRequest("미션오일", 48, 80_000)));

        assertThat(results).containsOnlyNulls();
        assertThat(jdbc.queryForList("SELECT code FROM service_item WHERE shop_id = ? AND code LIKE 'CUSTOM_%' ORDER BY code",
            String.class, shop)).containsExactly("CUSTOM_1", "CUSTOM_2");
        assertThat(jdbc.queryForList("SELECT sort_order FROM service_item WHERE shop_id = ? AND code LIKE 'CUSTOM_%' ORDER BY sort_order",
            Integer.class, shop)).containsExactly(7, 8);
    }

    @Test
    @DisplayName("같은 이름 두 건을 동시에 추가하면 한 건만 저장되고 다른 쪽은 409 CONFLICT(서버 오류 아님)")
    void sameName_onlyOneSaved() throws Exception {
        List<Throwable> results = runTogether(
            () -> itemService.createItem(shop, new ItemCreateRequest("냉각수", 24, 40_000)),
            () -> itemService.createItem(shop, new ItemCreateRequest("냉각수", 24, 40_000)));

        assertThat(results.stream().filter(t -> t == null)).hasSize(1);
        Throwable failed = results.stream().filter(t -> t != null).findFirst().orElseThrow();
        assertThat(failed).isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.CONFLICT));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM service_item WHERE shop_id = ? AND name = '냉각수'", Long.class, shop))
            .isEqualTo(1L);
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
