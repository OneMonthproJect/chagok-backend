package com.wanted.chagok.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.sql.SQLException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * V10~V12 (DB 개선 스터디 2회차) 검증: 조회 인덱스 4개의 칼럼·순서, 사업자등록번호 생성 칼럼 UNIQUE, 겹친 인덱스 삭제.
 * 서버 검사를 거치지 않고 SQL을 직접 넣어 DB가 막는지 오류 번호(1062)와 제약 이름까지 확인한다. 테스트마다 롤백된다.
 */
@Tag("db")
@SpringBootTest
@Transactional
class DbStudyMigrationTest {

    private static final int DUPLICATE_KEY = 1062;
    private static final String NOW = "2026-12-07 09:00:00";

    @Autowired
    private JdbcTemplate jdbc;

    private String indexColumns(String table, String index) {
        return jdbc.queryForObject("""
            SELECT GROUP_CONCAT(column_name ORDER BY seq_in_index) FROM information_schema.statistics
            WHERE table_schema = DATABASE() AND table_name = ? AND index_name = ?""", String.class, table, index);
    }

    private void insertShop(String name, String brn) {
        jdbc.update("INSERT INTO shop (name, phone, brn, created_at) VALUES (?, '02-0000-0000', ?, ?)", name, brn, NOW);
    }

    @Test
    @DisplayName("V10 조회 인덱스 4개가 계획한 칼럼 순서로 있다")
    void v10_indexes() {
        assertThat(indexColumns("reservation", "idx_reservation_shop_id_status_reserved_at")).isEqualTo("shop_id,status,reserved_at");
        assertThat(indexColumns("maintenance_record", "idx_maintenance_record_shop_id_record_date"))
            .isEqualTo("shop_id,record_date,service_item_id,record_type");
        assertThat(indexColumns("contact_log", "idx_contact_log_shop_id_contacted_at")).isEqualTo("shop_id,contacted_at");
        assertThat(indexColumns("customer", "idx_customer_shop_id_created_at")).isEqualTo("shop_id,created_at");
    }

    @Test
    @DisplayName("V11 같은 사업자등록번호를 다른 정비소에 넣으면 1062 uk_shop_brn_key, 빈 값('')은 여러 정비소에 허용")
    void v11_brnUnique() {
        assertThat(indexColumns("shop", "uk_shop_brn_key")).isEqualTo("brn_key");
        // 양성 대조: 빈 값은 NULL로 보아 여러 개 허용(V2 이전 정비소)
        insertShop("빈값 A", "");
        insertShop("빈값 B", "");
        insertShop("번호 A", "9000000001");
        Throwable thrown = catchThrowable(() -> insertShop("번호 B", "9000000001"));
        assertThat(thrown).isNotNull();
        SQLException sql = sqlException(thrown);
        assertThat(sql.getErrorCode()).isEqualTo(DUPLICATE_KEY);
        assertThat(sql.getMessage()).contains("uk_shop_brn_key");
        // 번호를 바꾸는 UPDATE도 막는다(54·68)
        insertShop("번호 C", "9000000002");
        Throwable updated = catchThrowable(() -> jdbc.update("UPDATE shop SET brn = '9000000001' WHERE name = '번호 C'"));
        assertThat(sqlException(updated).getErrorCode()).isEqualTo(DUPLICATE_KEY);
    }

    @Test
    @DisplayName("V12 겹치던 idx_staff_shop_id는 없고, FK 인덱스는 uk_staff_shop_id_id(shop_id, id)가 대신한다")
    void v12_redundantIndexDropped() {
        assertThat(indexColumns("staff", "idx_staff_shop_id")).isNull();
        assertThat(indexColumns("staff", "uk_staff_shop_id_id")).isEqualTo("shop_id,id");
    }

    private static SQLException sqlException(Throwable t) {
        for (Throwable cur = t; cur != null; cur = cur.getCause()) {
            if (cur instanceof SQLException e && e.getErrorCode() != 0) {
                return e;
            }
        }
        throw new AssertionError("SQLException 없음: " + t);
    }
}
