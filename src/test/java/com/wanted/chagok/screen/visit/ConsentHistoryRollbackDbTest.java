package com.wanted.chagok.screen.visit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.wanted.chagok.domain.customer.dto.CustomerCreateRequest;
import com.wanted.chagok.domain.customer.service.CustomerService;
import java.time.LocalDateTime;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * P2-B5 동의 이력의 롤백: 등록(06) 트랜잭션이 실패하면 고객과 이력이 함께 사라진다. 실제로 커밋·롤백을 봐야 해서 테스트 트랜잭션 밖에서 돌며,
 * 직접 커밋한 데이터는 끝에 지운다(다른 시험에 정비소·직원이 남지 않게 {@link ConsentHistoryApiDbTest}와 따로 둔다).
 * 앱 전체가 뜨므로 MySQL이 필요하다({@code ./gradlew dbTest}).
 */
@Tag("db")
@SpringBootTest
class ConsentHistoryRollbackDbTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private CustomerService customerService;

    @Autowired
    private PlatformTransactionManager txManager;

    private final String suffix = UUID.randomUUID().toString().substring(0, 8);

    @Test
    @DisplayName("롤백: 등록 트랜잭션이 실패하면 고객도 이력도 남지 않는다")
    void rollbackLeavesNoHistory() {
        long shop = insertShop("롤백카센터" + suffix);
        long staff = insertStaff(shop, "rb_" + suffix, "롤백직원", "OWNER");
        try {
            CustomerCreateRequest request = new CustomerCreateRequest("롤백고객", "010-3333-4444", true,
                new CustomerCreateRequest.VehicleInput("77가7777", "아반떼", 2020, 1000));
            assertThatThrownBy(() -> new TransactionTemplate(txManager).executeWithoutResult(s -> {
                customerService.register(shop, staff, request);
                throw new IllegalStateException("롤백 시험");
            })).isInstanceOf(IllegalStateException.class);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM customer_consent_history WHERE shop_id = ?", Integer.class, shop))
                .isZero();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM customer WHERE shop_id = ?", Integer.class, shop)).isZero();
        } finally {
            jdbc.update("DELETE FROM staff WHERE id = ?", staff);
            jdbc.update("DELETE FROM shop WHERE id = ?", shop);
        }
    }

    private long insertShop(String name) {
        jdbc.update("INSERT INTO shop (name, phone, created_at) VALUES (?, ?, ?)", name, "02-000-0000", LocalDateTime.now());
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private long insertStaff(long shop, String loginId, String name, String role) {
        jdbc.update("INSERT INTO staff (shop_id, login_id, password_hash, name, role, created_at) VALUES (?, ?, ?, ?, ?, ?)",
            shop, loginId, "x", name, role, LocalDateTime.now());
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }
}
