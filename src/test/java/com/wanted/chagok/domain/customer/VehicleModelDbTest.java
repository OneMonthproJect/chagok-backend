package com.wanted.chagok.domain.customer;

import static org.assertj.core.api.Assertions.assertThat;

import com.wanted.chagok.domain.customer.dto.VehicleModelListResponse;
import com.wanted.chagok.domain.customer.dto.VehicleModelListResponse.Item;
import com.wanted.chagok.domain.customer.service.CustomerService;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * API 61 우리 정비소 등록 차종 (chagok-docs#317 issuecomment-7364602686, PM 조건 ①~⑥): 실제 MySQL 콜레이션으로 묶음·표시 글자·대상·정렬·상한과
 * 정비소 격리(X22)를 확인한다. 빈 MySQL이 필요하다({@code ./gradlew dbTest}, CI db-test). 테스트 트랜잭션은 끝나면 롤백한다.
 */
@Tag("db")
@SpringBootTest
@Transactional
class VehicleModelDbTest {

    private static final LocalDateTime T0 = LocalDateTime.of(2026, 11, 1, 10, 0);

    @Autowired
    private CustomerService service;

    @Autowired
    private JdbcTemplate jdbc;

    private long shopA;
    private long shopB;
    private long customerA;
    private int plateSeq;

    @BeforeEach
    void shops() {
        shopA = insertShop("A정비소", "02-000-0061");
        shopB = insertShop("B정비소", "02-000-0062");
        customerA = insertCustomer(shopA, "ACTIVE");
    }

    @Test
    @DisplayName("묶음(조건 ②): 콜레이션이 같다고 보는 K5·k5·앞뒤 공백은 한 묶음, 표시 글자는 가장 최근 등록 차량의 값(앞뒤 공백 뺌)")
    void groupsByCollationAndShowsLatestSpelling() {
        insertVehicle(shopA, customerA, "k5", T0);
        insertVehicle(shopA, customerA, " K5 ", T0.plusDays(2));
        insertVehicle(shopA, customerA, "K5", T0.plusDays(1));

        VehicleModelListResponse result = service.findVehicleModels(shopA);

        assertThat(result.items()).containsExactly(new Item("K5", 3, T0.plusDays(2)));
        assertThat(result.totalModels()).isEqualTo(1);
    }

    @Test
    @DisplayName("표시 글자는 글자 순서가 아니라 최근 등록이 먼저: 바이너리로 더 큰 k5가 더 최근이면 k5")
    void latestWinsOverBinaryOrder() {
        insertVehicle(shopA, customerA, "K5", T0);
        insertVehicle(shopA, customerA, "k5", T0.plusDays(1));

        assertThat(service.findVehicleModels(shopA).items()).containsExactly(new Item("k5", 2, T0.plusDays(1)));
    }

    @Test
    @DisplayName("묶음 안 최근 등록 시각이 같으면 표시 글자는 바이너리 오름차순(대문자 먼저)")
    void tieOnLatestPicksBinaryAscending() {
        insertVehicle(shopA, customerA, "sm6", T0);
        insertVehicle(shopA, customerA, "SM6", T0);
        insertVehicle(shopA, customerA, "Sm6", T0);

        assertThat(service.findVehicleModels(shopA).items()).containsExactly(new Item("SM6", 3, T0));
    }

    @Test
    @DisplayName("대상: 차종 NULL·빈 문자열·공백만은 빼고, 익명화 고객 차량은 빼고, 비활성 고객·비활성 차량은 포함")
    void targetVehicles() {
        insertVehicle(shopA, customerA, null, T0);
        insertVehicle(shopA, customerA, "", T0);
        insertVehicle(shopA, customerA, "   ", T0);
        long anonymized = insertCustomer(shopA, "ANONYMIZED");
        insertVehicle(shopA, anonymized, "익명고객차", T0);
        insertVehicle(shopA, anonymized, "쏘렌토", T0.plusDays(5));
        long inactive = insertCustomer(shopA, "INACTIVE");
        insertVehicle(shopA, inactive, "쏘렌토", T0.plusDays(1));
        long inactiveVehicle = insertVehicle(shopA, customerA, "아반떼", T0.plusDays(2));
        jdbc.update("UPDATE vehicle SET active = FALSE WHERE id = ?", inactiveVehicle);

        VehicleModelListResponse result = service.findVehicleModels(shopA);

        assertThat(result.items()).containsExactly(
            new Item("아반떼", 1, T0.plusDays(2)),
            new Item("쏘렌토", 1, T0.plusDays(1)));
        assertThat(result.totalModels()).isEqualTo(2);
    }

    @Test
    @DisplayName("X22: A 정비소 결과에 B 정비소의 차종·대수·등록 시각이 섞이지 않는다(같은 이름이어도)")
    void x22_noMixingAcrossShops() {
        insertVehicle(shopA, customerA, "그랜저", T0);
        long customerB = insertCustomer(shopB, "ACTIVE");
        insertVehicle(shopB, customerB, "그랜저", T0.plusDays(3));
        insertVehicle(shopB, customerB, "그랜저", T0.plusDays(4));
        insertVehicle(shopB, customerB, "B만있는차", T0.plusDays(5));

        VehicleModelListResponse a = service.findVehicleModels(shopA);
        VehicleModelListResponse b = service.findVehicleModels(shopB);

        assertThat(a.items()).containsExactly(new Item("그랜저", 1, T0));
        assertThat(a.totalModels()).isEqualTo(1);
        assertThat(b.items()).containsExactly(
            new Item("B만있는차", 1, T0.plusDays(5)),
            new Item("그랜저", 2, T0.plusDays(4)));
        assertThat(b.totalModels()).isEqualTo(2);
    }

    @Test
    @DisplayName("정렬: 최근 등록 내림차순, 같으면 글자 바이너리 오름차순")
    void ordering() {
        insertVehicle(shopA, customerA, "모닝", T0);
        insertVehicle(shopA, customerA, "레이", T0.plusDays(1));
        insertVehicle(shopA, customerA, "Avante", T0.plusDays(1));
        insertVehicle(shopA, customerA, "아반떼", T0.plusDays(1));

        assertThat(service.findVehicleModels(shopA).items()).extracting(Item::model)
            .containsExactly("Avante", "레이", "아반떼", "모닝");
    }

    @Test
    @DisplayName("상한: 301묶음이면 items는 최근 300개(가장 오래된 묶음이 빠짐), totalModels는 301")
    void limit300() {
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < 301; i++) {
            rows.add(new Object[] {shopA, customerA, "P61-" + i, "모델" + i, T0.plusMinutes(i)});
        }
        jdbc.batchUpdate("INSERT INTO vehicle (shop_id, customer_id, plate_number, model, created_at, updated_at) VALUES (?, ?, ?, ?, ?, NOW())",
            rows);

        VehicleModelListResponse result = service.findVehicleModels(shopA);

        assertThat(result.totalModels()).isEqualTo(301);
        assertThat(result.items()).hasSize(300);
        assertThat(result.items().get(0)).isEqualTo(new Item("모델300", 1, T0.plusMinutes(300)));
        assertThat(result.items()).extracting(Item::model).doesNotContain("모델0");
    }

    @Test
    @DisplayName("차량이 없는 정비소는 빈 목록·0")
    void emptyShop() {
        VehicleModelListResponse result = service.findVehicleModels(shopB);

        assertThat(result.items()).isEmpty();
        assertThat(result.totalModels()).isZero();
    }

    private long insertShop(String name, String phone) {
        jdbc.update("INSERT INTO shop (name, phone, status, created_at) VALUES (?, ?, 'ACTIVE', NOW())", name, phone);
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private long insertCustomer(long shopId, String status) {
        plateSeq++;
        jdbc.update("INSERT INTO customer (shop_id, name, phone, consent, status, anonymized_at, created_at, updated_at)"
                + " VALUES (?, ?, ?, FALSE, ?, ?, NOW(), NOW())",
            shopId, "고객" + plateSeq, String.format("010-0061-%04d", plateSeq), status,
            "ANONYMIZED".equals(status) ? LocalDateTime.now() : null);
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private long insertVehicle(long shopId, long customerId, String model, LocalDateTime createdAt) {
        plateSeq++;
        jdbc.update("INSERT INTO vehicle (shop_id, customer_id, plate_number, model, created_at, updated_at) VALUES (?, ?, ?, ?, ?, NOW())",
            shopId, customerId, "61가" + plateSeq, model, createdAt);
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }
}
