package com.wanted.chagok.domain.part;

import static org.assertj.core.api.Assertions.assertThat;

import com.wanted.chagok.domain.part.dto.MovementCreateRequest;
import com.wanted.chagok.global.TestLockWaits;
import com.wanted.chagok.domain.part.dto.PartCreateRequest;
import com.wanted.chagok.domain.part.entity.Part;
import com.wanted.chagok.domain.part.service.PartService;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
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
 * API 81 입출고를 같은 부품에 두 요청이 동시에 보낼 때 (chagok-docs#335 계약 3장 — 동시 출고에도 음수 재고 없음, chagok-backend#235).
 * 서비스는 부품 행을 잠근 뒤({@code SELECT … FOR UPDATE}) version·현재고를 본다. 두 요청이 같은 {@code version}을 들고 오면 먼저 잠근 쪽만
 * 반영되고 다른 쪽은 409 {@code CONCURRENT_MODIFICATION}(서버 오류·음수 재고 아님)이다. 시험 스레드가 부품 행을 쥔 채 두 요청을 모두 대기시킨 뒤 풀어
 * 트랜잭션이 반드시 겹치게 한다(차례로 실행돼도 통과하던 이전 방식은 잠금을 빼도 실패하지 않았다, chagok-backend#279).
 *
 * <p>스레드마다 별도 트랜잭션이어야 하므로 클래스에 {@code @Transactional}을 붙이지 않고, 넣은 행은 {@code @AfterEach}에서 지운다.
 * 빈 MySQL이 필요하다({@code ./gradlew dbTest}, CI db-test).
 */
@Tag("db")
@SpringBootTest
class PartMoveConcurrencyDbTest {

    @Autowired
    private PartService partService;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate tx;

    @Autowired
    private PlatformTransactionManager txManager;

    @Autowired
    private EntityManager em;

    private long shop;
    private long staff;
    private long part;

    @BeforeEach
    void data() {
        // INSERT와 LAST_INSERT_ID()는 같은 연결이어야 하므로 한 트랜잭션(한 연결)으로 묶는다.
        tx.executeWithoutResult(status -> {
            jdbc.update("INSERT INTO shop (name, phone, status, created_at) VALUES ('재고동시출고시험', '02-900-0081', 'ACTIVE', NOW())");
            shop = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
            jdbc.update("INSERT INTO staff (shop_id, login_id, password_hash, name, role, password_change_required, created_at) "
                + "VALUES (?, ?, 'x', '재고사장', 'OWNER', FALSE, NOW())", shop, "part_conc_" + shop);
            staff = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        });
        part = partService.create(shop, staff, new PartCreateRequest("CC-1", "동시 출고 부품", "ETC", null, null, "EA",
            new BigDecimal("5"), BigDecimal.ZERO, null, null)).partId();
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM stock_movement WHERE shop_id = ?", shop);
        jdbc.update("DELETE FROM part WHERE shop_id = ?", shop);
        jdbc.update("DELETE FROM staff WHERE shop_id = ?", shop);
        jdbc.update("DELETE FROM shop WHERE id = ?", shop);
    }

    @Test
    @DisplayName("현재고 5에 같은 version으로 3개 출고 두 건을 동시에 보내면 한 건만 반영(현재고 2)되고 다른 쪽은 409 CONCURRENT_MODIFICATION")
    void sameVersionOutflows_onlyOneApplied() throws Exception {
        MovementCreateRequest dispose = new MovementCreateRequest("DISPOSE", new BigDecimal("3"), null, 0);

        List<Throwable> results = runBlockedBehindPartLock(
            () -> partService.move(shop, staff, part, dispose),
            () -> partService.move(shop, staff, part, dispose));

        assertThat(results.stream().filter(t -> t == null)).hasSize(1);
        Throwable failed = results.stream().filter(t -> t != null).findFirst().orElseThrow();
        assertThat(failed).isInstanceOfSatisfying(BusinessException.class,
            e -> assertThat(e.code()).isEqualTo(ErrorCode.CONCURRENT_MODIFICATION));
        assertThat(jdbc.queryForObject("SELECT current_quantity FROM part WHERE id = ?", BigDecimal.class, part))
            .isEqualByComparingTo("2");
        assertThat(jdbc.queryForObject("SELECT version FROM part WHERE id = ?", Integer.class, part)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stock_movement WHERE part_id = ? AND type = 'DISPOSE'",
            Integer.class, part)).isEqualTo(1);
    }

    @Test
    @DisplayName("같은 version의 출고(재고 초과)·반품을 동시에 보내도 결과는 순서와 무관하게 현재고 0 — 한쪽만 반영, 다른 쪽은 재고 부족 또는 version 409")
    void retryAfterConflict_insufficientStock() throws Exception {
        partService.move(shop, staff, part, new MovementCreateRequest("DISPOSE", new BigDecimal("3"), null, 0));

        List<Throwable> results = runBlockedBehindPartLock(
            () -> partService.move(shop, staff, part, new MovementCreateRequest("DISPOSE", new BigDecimal("3"), null, 1)),
            () -> partService.move(shop, staff, part, new MovementCreateRequest("SUPPLIER_RETURN", new BigDecimal("2"), null, 1)));

        // 3개 출고는 재고 부족, 2개 반품은 성공 — 어느 순서로 잠가도 결과가 같다(먼저 반품이 되면 출고는 version 409)
        assertThat(results.stream().filter(t -> t == null)).hasSize(1);
        Throwable failed = results.stream().filter(t -> t != null).findFirst().orElseThrow();
        assertThat(failed).isInstanceOfSatisfying(BusinessException.class,
            e -> assertThat(e.code()).isIn(ErrorCode.INSUFFICIENT_STOCK, ErrorCode.CONCURRENT_MODIFICATION));
        assertThat(jdbc.queryForObject("SELECT current_quantity FROM part WHERE id = ?", BigDecimal.class, part))
            .isEqualByComparingTo("0");
    }

    // 참고: 81은 version이 순서를 세우므로 이 시험만으로는 「행 잠금이 음수를 막는다」를 따로 증명하지 못한다.
    // version 없이 차감하는 정비 사용(12·84)의 동시 차감은 VisitPartsDbTest가 본다.

    /**
     * 시험 스레드가 그 부품 행을 {@code FOR UPDATE}로 쥔 채 두 호출을 시작해 둘 다 행 잠금 앞에서 기다리는 것을 확인한 뒤({@link TestLockWaits}) 놓는다.
     * 두 트랜잭션이 반드시 겹치므로, 차례로 실행돼도 통과하던 시험과 달리 행 잠금을 빼면 실패한다. 각 결과는 성공이면 null, 실패면 던져진 예외.
     */
    private List<Throwable> runBlockedBehindPartLock(Runnable first, Runnable second) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Throwable>> futures = new ArrayList<>();
            tx.executeWithoutResult(status -> {
                jdbc.queryForObject("SELECT id FROM part WHERE id = ? FOR UPDATE", Long.class, part);
                for (Runnable call : List.of(first, second)) {
                    Callable<Throwable> task = () -> {
                        try {
                            call.run();
                            return null;
                        } catch (Throwable t) {
                            return t;
                        }
                    };
                    futures.add(pool.submit(task));
                }
                // 1초 sleep으로 「기다리고 있을 것」이라 가정하지 않고, 두 호출이 모두 부품 행 잠금 앞에서 기다리는 것을 확인한 뒤 놓는다(BE5-3)
                TestLockWaits.awaitBlocked(jdbc, "from part%for update", 2);
            });
            List<Throwable> results = new ArrayList<>();
            for (Future<Throwable> f : futures) {
                results.add(f.get(30, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("78 정보 수정이 읽은 뒤 version을 올리지 않는 수량 변경(2차 정비 차감 자리)이 먼저 커밋돼도 현재고를 옛 값으로 덮어쓰지 않는다 (@DynamicUpdate)")
    void infoChange_doesNotOverwriteQuantityChangedMeanwhile() {
        TransactionTemplate other = new TransactionTemplate(txManager);
        other.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        tx.executeWithoutResult(status -> {
            Part p = em.find(Part.class, part); // 현재고 5를 읽은 상태
            other.executeWithoutResult(s -> jdbc.update("UPDATE part SET current_quantity = 2 WHERE id = ?", part));
            p.changeInfo(new Part.PartInfo(p.getPartNo(), "이름 바꿈", p.getCategory(), p.getManufacturer(), p.getSpec(),
                p.getSafetyQuantity(), p.getLocation(), p.getSupplierName()));
        });

        assertThat(jdbc.queryForObject("SELECT current_quantity FROM part WHERE id = ?", BigDecimal.class, part))
            .isEqualByComparingTo("2");
        assertThat(jdbc.queryForObject("SELECT name FROM part WHERE id = ?", String.class, part)).isEqualTo("이름 바꿈");
    }
}
