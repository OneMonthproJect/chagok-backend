package com.wanted.chagok.domain.customer;

import static org.assertj.core.api.Assertions.assertThat;

import com.wanted.chagok.domain.customer.dto.CustomerCreateRequest;
import com.wanted.chagok.domain.customer.repository.VehicleRepository;
import com.wanted.chagok.domain.customer.service.CustomerService;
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
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 차량 추가(API 08 {@code addVehicle})와 고객 비활성화(43)가 겹쳐도 교착 없이 끝나는지 본다 (chagok-backend#277).
 * 43·45·49는 차량(id 오름차순) → 고객 순으로 잠그는데, 차량 추가가 고객을 먼저 잠그고 새 차량을 넣으면 앞쪽이 쥔 차량 범위(갭)에서
 * 기다리다 서로를 기다릴 수 있다. 스레드마다 별도 트랜잭션이라 클래스에 {@code @Transactional}을 붙이지 않고 넣은 행은 직접 지운다.
 * 빈 MySQL이 필요하다({@code ./gradlew dbTest}, CI db-test).
 */
@Tag("db")
@SpringBootTest
class VehicleAddLockOrderDbTest {

    @Autowired
    private CustomerService service;

    @Autowired
    private VehicleRepository vehicles;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate tx;

    private long shop;
    private long customer;

    @BeforeEach
    void data() {
        jdbc.update("INSERT INTO shop (name, phone, status, created_at) VALUES ('차량추가잠금시험', '02-900-0278', 'ACTIVE', NOW())");
        shop = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        jdbc.update("INSERT INTO customer (shop_id, name, phone, consent, created_at, updated_at) VALUES (?, '잠금시험고객', '010-9000-0278', FALSE, NOW(), NOW())", shop);
        customer = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        jdbc.update("INSERT INTO vehicle (shop_id, customer_id, plate_number, model, model_year, latest_mileage, created_at, updated_at) VALUES (?, ?, '78가0278', '아반떼', 2018, 50000, NOW(), NOW())",
            shop, customer);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM vehicle WHERE shop_id = ?", shop);
        jdbc.update("DELETE FROM customer WHERE shop_id = ?", shop);
        jdbc.update("DELETE FROM shop WHERE id = ?", shop);
    }

    @org.springframework.beans.factory.annotation.Value("${spring.datasource.url}")
    private String url;

    /** 진단 전용(머지하지 않는 브랜치): CI의 일회용 MySQL root로 접속해 마지막 교착 상세를 읽는다. */
    private String innodbDeadlockSection() {
        try (java.sql.Connection c = java.sql.DriverManager.getConnection(url, "root", "root");
             java.sql.Statement st = c.createStatement();
             java.sql.ResultSet rs = st.executeQuery("SHOW ENGINE INNODB STATUS")) {
            rs.next();
            String status = rs.getString("Status");
            int from = status.indexOf("LATEST DETECTED DEADLOCK");
            if (from < 0) {
                return "(LATEST DETECTED DEADLOCK 없음)";
            }
            int to = status.indexOf("TRANSACTIONS
", from);
            return status.substring(from, to < 0 ? Math.min(status.length(), from + 6000) : to);
        } catch (Exception e) {
            return "(INNODB STATUS 읽기 실패: " + e + ")";
        }
    }

    @Test
    @DisplayName("비활성화(43)가 차량을 잠근 채 고객 잠금으로 가는 사이 차량 추가가 끼어들어도 교착 없이 둘 다 끝난다")
    void addVehicleWhileDeactivateHoldsVehicles() throws Exception {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Throwable> add = tx.execute(status -> {
                    // 43의 첫 단계: 그 고객의 차량을 잠근다
                    vehicles.findForUpdateByShopIdAndCustomerIdOrderByIdAsc(shop, customer);
                    Callable<Throwable> call = () -> {
                        try {
                            service.addVehicle(shop, customer, new CustomerCreateRequest.VehicleInput("78나0279", "쏘나타", 2020, 1000));
                            return null;
                        } catch (Throwable t) {
                            return t;
                        }
                    };
                    Future<Throwable> started = pool.submit(call);
                    try {
                        Thread.sleep(1000); // 차량 추가가 먼저 도착해 기다리는 동안 쥐고 있는다
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    // 43의 둘째 단계: 고객을 잠근다(같은 트랜잭션이라 차량은 다시 잠가도 이미 쥐고 있다)
                    service.lockCustomerForDeactivate(shop, customer);
                    return started;
            });
            assertThat(add.get(30, TimeUnit.SECONDS)).as("차량 추가 결과(교착이면 예외)").isNull();
        } catch (Throwable t) {
            throw new AssertionError("교착 진단
" + innodbDeadlockSection() + "
원인: " + t, t);
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM vehicle WHERE shop_id = ?", Long.class, shop)).isEqualTo(2L);
    }
}
