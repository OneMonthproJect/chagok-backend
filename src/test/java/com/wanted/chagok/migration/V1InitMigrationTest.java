package com.wanted.chagok.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.transaction.annotation.Transactional;

/**
 * V1__init.sql 검증 — chagok-docs 07 6.3 체크리스트 V1-1 ~ V1-10, V1-12, V1-13 (TEST 명세서 6.1).
 * V7(동의 이력, chagok-backend#210)까지 적용된 DB 기준이다. V1-1·V1-2·V1-8·V1-12·V1-13은 V2~V7 기대값으로 옮겼다(아래 LIMIT).
 *
 * <p>서버 검증을 거치지 않고 SQL을 직접 넣어 DB 제약이 막는지 본다. 거부는 MySQL 오류 번호까지 확인한다
 * (1452 FK, 3819 CHECK, 1062 UNIQUE, 1364 기본값 없음). 다른 이유로 실패해도 통과로 세지 않기 위해서다.
 * 같은 모양의 정상 INSERT가 성공하는 것도 함께 확인한다(양성 대조).
 *
 * <p>테스트마다 트랜잭션이 롤백되므로 DB에 행이 남지 않는다. MySQL이 필요하다: {@code ./gradlew dbTest}
 * (CI는 backend-ci의 db-test 작업, 빈 MySQL 8.0). V1-11(시연 시드 적용)은 시드 이슈에서 확인한다.
 *
 * <p>담당 정비사(D-51·D-57): {@code reservation.assignee_staff_id}와 {@code maintenance_record.staff_id}는
 * {@code staff(shop_id, id)}를 가리키는 복합 FK다. V1-2(이름·칼럼 조합)와 V1-4(다른 정비소 거부 + 같은 정비소 허용),
 * 담당 필수 확인(V1-4 보강)에서 본다.
 *
 * <p>LIMIT: 이 테스트는 최신 마이그레이션까지 적용된 DB에서 돌므로, 버전이 들어올 때마다 기대값을 그 버전 기준으로 옮긴다(07 6장).
 * V2(P0-나머지)에서 옮긴 것: V1-1(테이블 11개: 이력 표 2개)·V1-2(이력 표 FK·UNIQUE, {@code maintenance_record}
 * UNIQUE(shop_id, id))·V1-8({@code IN_PROGRESS}·{@code NO_SHOW} 허용)·V1-12({@code inspect_result},
 * {@code maintenance_record.updated_at}·{@code version}, {@code customer.version}·{@code vehicle.version}, 이력 표)·
 * V1-13(타임스탬프 칼럼 수: {@code maintenance_record.updated_at}, 이력 표 {@code created_at}).
 * V3(P1, #134)에서 옮긴 것: V1-1(테이블 13개: {@code contact_log}·{@code terms_agreement})·V1-2(복합 FK 11개,
 * 단일 FK 17개, {@code terms_agreement} UNIQUE)·V1-12({@code staff.active}, {@code contact_log}·{@code terms_agreement} 칼럼)·
 * V1-13(타임스탬프 칼럼 17개).
 * V4(D-56, #153)에서 옮긴 것: V1-12({@code customer.status}·{@code anonymized_at}·{@code vehicle.active}가 칼럼 목록에 들어옴,
 * 이전의 "없어야 할 칼럼" 확인은 없앰). V1-12는 CHECK 이름 2개({@code ck_customer_status}·{@code ck_customer_status_anonymized_at})도 본다.
 * 새 칼럼의 기본값·CHECK 거부·묶음 CHECK(07 3.4)는 V4 테스트가 따로 본다.
 * V5(#224)에서 옮긴 것: V1-1(버전 목록에 5)·V1-12({@code reservation.canceled_at}이 칼럼 목록에, CHECK 이름
 * {@code ck_reservation_canceled_at_status}). 값 규칙은 V5 테스트가 따로 본다.
 * V6(#207)에서 옮긴 것: V1-1(테이블 14개: {@code message_template}, 버전 목록에 6)·V1-2(단일 FK 19개, UNIQUE)·V1-12(칼럼 목록,
 * CHECK 이름 {@code ck_message_template_type})·V1-13(타임스탬프 칼럼 19개). 값 규칙은 V6 테스트가 따로 본다.
 * V7(P2-B5, #210)에서 옮긴 것: V1-1(테이블 15개, 버전 목록에 7)·V1-2(복합 FK 12개·단일 FK 21개, 인덱스)·V1-12(이력 표 칼럼,
 * CHECK 이름 {@code ck_customer_consent_history_source}). 이력 표는 {@code created_at}·{@code updated_at}이 없어 V1-13 개수는 그대로다.
 * 값 규칙은 V7 테스트가 따로 본다.
 * V8(P2 확장 스키마 통합 — 재고 #235·사업장정보 #232·취소 사유/연락 연결 #233, 사용자 결정으로 한 파일)에서 옮긴 것: V1-1(표 21개, 버전 목록에 8)·
 * V1-2(복합 FK 17·단일 28·UNIQUE·인덱스)·V1-12(칼럼 목록, CHECK 이름)·V1-13(타임스탬프 칼럼 28개). 값 규칙은 v8_ 테스트가 따로 본다.
 * V9(예약 칸 수 #264)에서 옮긴 것: V1-1(버전 목록에 9)·V1-12(slot_count 칼럼, ck_reservation_slot_count). 값 규칙은 v9_ 테스트가 따로 본다.
 * V10(shop.brn UNIQUE, chagok-docs#349)에서 옮긴 것: V1-1(버전 목록에 10)·V1-2(UNIQUE uk_shop_brn_key)·V1-12(brn_key 칼럼). 값 규칙은 v10_ 테스트가 따로 본다.
 * 명세가 바뀐 만큼만 옮기는 것이고 검증을 약하게 하는 것이 아니다(CONVENTIONS 12장).
 */
@Tag("db")
@SpringBootTest
@Transactional
class V1InitMigrationTest {

    private static final int FK_VIOLATION = 1452;
    private static final int CHECK_VIOLATION = 3819;
    private static final int DUPLICATE_KEY = 1062;
    private static final int NO_DEFAULT_VALUE = 1364;
    private static final int COLUMN_CANNOT_BE_NULL = 1048;

    private static final String NOW = "2026-11-22 09:00:00";
    private static final String TODAY = "2026-11-22";
    private static final String VISIT_KEY = "00000000-0000-0000-0000-000000000001";

    private static final List<String> TABLES = List.of(
        "platform_admin", "shop", "staff", "customer", "service_item",
        "vehicle", "maintenance_record", "reservation", "reservation_item",
        "maintenance_record_revision", "reservation_revision",
        "contact_log", "terms_agreement", "message_template", "customer_consent_history",
        // V8 P2 확장: 재고 (#235)·사업장정보 (#232)
        "part", "stock_movement", "maintenance_part_usage", "shop_business_hours", "shop_closure", "shop_change_log");

    private static final String VEHICLE_SQL =
        "INSERT INTO vehicle (shop_id, customer_id, plate_number, created_at, updated_at) VALUES (?, ?, ?, ?, ?)";
    private static final String RECORD_SQL =
        // V2부터 updated_at NOT NULL (DEFAULT 없음). 호출부 인자 수를 그대로 두려고 updated_at은 NOW 상수로 넣는다
        "INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date,"
            + " record_type, source, staff_id, created_at, updated_at)"
            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, '" + NOW + "')";
    // 인자 순서: shop_id, vehicle_id, reserved_at, status, assignee_staff_id(담당), created_by_staff_id(등록자), 시각 2개
    private static final String RESERVATION_SQL =
        "INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, assignee_staff_id, created_by_staff_id,"
            + " created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)";
    private static final String RESERVATION_ITEM_SQL =
        "INSERT INTO reservation_item (shop_id, reservation_id, service_item_id, created_at) VALUES (?, ?, ?, ?)";
    private static final String SERVICE_ITEM_SQL =
        "INSERT INTO service_item (shop_id, code, name, cycle_months, cycle_km, sort_order, created_at)"
            + " VALUES (?, ?, ?, ?, ?, ?, ?)";

    @Autowired
    private DataSource dataSource;

    @Autowired
    private Flyway flyway;

    private JdbcTemplate jdbc;

    // 정비소 A·B에 같은 모양의 데이터를 하나씩 만든다 (이 INSERT들이 같은 정비소 정상 저장의 양성 대조)
    private long shopA;
    private long shopB;
    private long staffA;     // A 정비소 사장
    private long mechanicA;  // A 정비소 정비사 (등록자와 다른 담당 정비사의 양성 대조)
    private long staffB;     // B 정비소 사장
    private long customerA;
    private long customerB;
    private long itemA;
    private long itemB;
    private long vehicleA;
    private long vehicleB;
    private long reservationA;
    private long reservationB;

    @BeforeEach
    void setUp() {
        jdbc = new JdbcTemplate(dataSource);

        shopA = insert("INSERT INTO shop (name, phone, created_at) VALUES (?, ?, ?)", "V1 검증 A", "02-0000-0001", NOW);
        shopB = insert("INSERT INTO shop (name, phone, created_at) VALUES (?, ?, ?)", "V1 검증 B", "02-0000-0002", NOW);
        staffA = insertStaff(shopA, "v1test_owner_a", "OWNER");
        mechanicA = insertStaff(shopA, "v1test_mech_a", "MECHANIC");
        staffB = insertStaff(shopB, "v1test_owner_b", "OWNER");
        customerA = insertCustomer(shopA);
        customerB = insertCustomer(shopB);
        // 같은 code가 정비소만 다르면 허용된다 (UNIQUE(shop_id, code))
        itemA = insert(SERVICE_ITEM_SQL, shopA, "ENGINE_OIL", "엔진오일", 6, 10000, 1, NOW);
        itemB = insert(SERVICE_ITEM_SQL, shopB, "ENGINE_OIL", "엔진오일", 6, 10000, 1, NOW);
        vehicleA = insert(VEHICLE_SQL, shopA, customerA, "12가3456", NOW, NOW);
        vehicleB = insert(VEHICLE_SQL, shopB, customerB, "34나5678", NOW, NOW);
        // P0-핵심 모양: 담당 = 등록자 (서버가 등록자로 채움, 07 3.8)
        reservationA = insert(RESERVATION_SQL,
            shopA, vehicleA, "2026-11-23 10:00:00", "RESERVED", staffA, staffA, NOW, NOW);
        reservationB = insert(RESERVATION_SQL,
            shopB, vehicleB, "2026-11-23 10:00:00", "RESERVED", staffB, staffB, NOW, NOW);
    }

    @Test
    @DisplayName("V1-1 빈 DB에 V1→V10 적용·앱 기동(validate) 성공, 테이블 21개")
    void v1_1_appliedAndFifteenTables() {
        // 이 테스트가 실행된다는 것 자체가 Spring 컨텍스트(Flyway 적용 + ddl-auto: validate) 기동 성공이다
        for (String version : List.of("1", "2", "3", "4", "5", "6", "7", "8", "9", "10")) {
            Map<String, Object> history = jdbc.queryForMap(
                "SELECT version, success FROM flyway_schema_history WHERE version = ?", version);
            assertThat(history.get("success")).as("flyway V%s success", version).isIn(true, 1, (byte) 1);
        }

        Set<String> tables = new TreeSet<>(jdbc.queryForList(
            "SELECT table_name AS t FROM information_schema.tables"
                + " WHERE table_schema = DATABASE() AND table_name <> 'flyway_schema_history'",
            String.class));
        assertThat(tables).containsExactlyInAnyOrderElementsOf(TABLES);
    }

    @Test
    @DisplayName("V1-2 FK: 복합 17개 + 단일 28개(shop_id 19, 계정 8, admin 1)의 이름·칼럼 조합, 모두 RESTRICT")
    void v1_2_foreignKeys() {
        List<Map<String, Object>> rows = jdbc.queryForList(
            "SELECT rc.constraint_name AS name, rc.table_name AS child, rc.referenced_table_name AS parent,"
                + " rc.delete_rule AS del, rc.update_rule AS upd,"
                + " GROUP_CONCAT(k.column_name ORDER BY k.ordinal_position) AS cols,"
                + " GROUP_CONCAT(k.referenced_column_name ORDER BY k.ordinal_position) AS ref_cols"
                + " FROM information_schema.referential_constraints rc"
                + " JOIN information_schema.key_column_usage k"
                + "   ON k.constraint_schema = rc.constraint_schema"
                + "  AND k.constraint_name = rc.constraint_name"
                + "  AND k.table_name = rc.table_name"
                + " WHERE rc.constraint_schema = DATABASE()"
                + " GROUP BY rc.constraint_name, rc.table_name, rc.referenced_table_name, rc.delete_rule, rc.update_rule");

        Map<String, String> actual = new TreeMap<>();
        for (Map<String, Object> r : rows) {
            actual.put((String) r.get("name"),
                r.get("child") + "(" + r.get("cols") + ")->" + r.get("parent") + "(" + r.get("ref_cols") + ")");
            // MySQL은 기본값(RESTRICT)을 NO ACTION으로 표시한다. InnoDB에서는 둘이 같다
            assertThat((String) r.get("del")).as("delete rule of %s", r.get("name")).isIn("NO ACTION", "RESTRICT");
            assertThat((String) r.get("upd")).as("update rule of %s", r.get("name")).isIn("NO ACTION", "RESTRICT");
        }

        Map<String, String> expectedComposite = new TreeMap<>(Map.ofEntries(
            // 복합 FK 12개 (07 5.1): 기존 6개 + 담당 정비사 2개 (D-51·D-57) + 이력 표 2개 (V2) + 연락 기록 1개 (V3) + 동의 이력 고객 1개 (V7)
            Map.entry("fk_vehicle_customer", "vehicle(shop_id,customer_id)->customer(shop_id,id)"),
            Map.entry("fk_maintenance_record_vehicle", "maintenance_record(shop_id,vehicle_id)->vehicle(shop_id,id)"),
            Map.entry("fk_maintenance_record_service_item",
                "maintenance_record(shop_id,service_item_id)->service_item(shop_id,id)"),
            Map.entry("fk_reservation_vehicle", "reservation(shop_id,vehicle_id)->vehicle(shop_id,id)"),
            Map.entry("fk_reservation_item_reservation",
                "reservation_item(shop_id,reservation_id)->reservation(shop_id,id)"),
            Map.entry("fk_reservation_item_service_item",
                "reservation_item(shop_id,service_item_id)->service_item(shop_id,id)"),
            Map.entry("fk_reservation_assignee_staff", "reservation(shop_id,assignee_staff_id)->staff(shop_id,id)"),
            Map.entry("fk_maintenance_record_staff", "maintenance_record(shop_id,staff_id)->staff(shop_id,id)"),
            Map.entry("fk_maintenance_record_revision_maintenance_record",
                "maintenance_record_revision(shop_id,record_id)->maintenance_record(shop_id,id)"),
            Map.entry("fk_reservation_revision_reservation",
                "reservation_revision(shop_id,reservation_id)->reservation(shop_id,id)"),
            Map.entry("fk_contact_log_customer", "contact_log(shop_id,customer_id)->customer(shop_id,id)"),
            // V7 (P2-B5): 동의 이력의 고객 (요청 값이라 복합)
            Map.entry("fk_customer_consent_history_customer",
                "customer_consent_history(shop_id,customer_id)->customer(shop_id,id)"),
            // V8 재고 (#235): 같은 정비소의 부품·차량만 (07 5.1, I-3)
            Map.entry("fk_stock_movement_part", "stock_movement(shop_id,part_id)->part(shop_id,id)"),
            Map.entry("fk_stock_movement_vehicle", "stock_movement(shop_id,vehicle_id)->vehicle(shop_id,id)"),
            Map.entry("fk_maintenance_part_usage_part", "maintenance_part_usage(shop_id,part_id)->part(shop_id,id)"),
            Map.entry("fk_maintenance_part_usage_vehicle",
                "maintenance_part_usage(shop_id,vehicle_id)->vehicle(shop_id,id)"),
            // V8 연락 연결 (#233): 「예약함」 연락에서 등록한 예약 → 같은 정비소의 그 연락 (softy20 리뷰로 단일 → 복합)
            Map.entry("fk_reservation_contact_log", "reservation(shop_id,contact_log_id)->contact_log(shop_id,id)")));

        Map<String, String> expectedSingle = new TreeMap<>(Map.ofEntries(
            // 단일 FK: shop_id 13개 (이력 표 2개 + V3 표 2개 + V6 message_template + V7 동의 이력 포함)
            Map.entry("fk_staff_shop", "staff(shop_id)->shop(id)"),
            Map.entry("fk_customer_shop", "customer(shop_id)->shop(id)"),
            Map.entry("fk_service_item_shop", "service_item(shop_id)->shop(id)"),
            Map.entry("fk_vehicle_shop", "vehicle(shop_id)->shop(id)"),
            Map.entry("fk_maintenance_record_shop", "maintenance_record(shop_id)->shop(id)"),
            Map.entry("fk_reservation_shop", "reservation(shop_id)->shop(id)"),
            Map.entry("fk_reservation_item_shop", "reservation_item(shop_id)->shop(id)"),
            Map.entry("fk_maintenance_record_revision_shop", "maintenance_record_revision(shop_id)->shop(id)"),
            Map.entry("fk_reservation_revision_shop", "reservation_revision(shop_id)->shop(id)"),
            Map.entry("fk_contact_log_shop", "contact_log(shop_id)->shop(id)"),
            Map.entry("fk_terms_agreement_shop", "terms_agreement(shop_id)->shop(id)"),
            Map.entry("fk_message_template_shop", "message_template(shop_id)->shop(id)"),
            Map.entry("fk_customer_consent_history_shop", "customer_consent_history(shop_id)->shop(id)"),
            // V8 재고 (#235)·사업장정보 (#232). 사업장 변경 이력의 actor_id는 직원·관리자라 FK 없음
            Map.entry("fk_part_shop", "part(shop_id)->shop(id)"),
            Map.entry("fk_stock_movement_shop", "stock_movement(shop_id)->shop(id)"),
            Map.entry("fk_maintenance_part_usage_shop", "maintenance_part_usage(shop_id)->shop(id)"),
            Map.entry("fk_shop_business_hours_shop", "shop_business_hours(shop_id)->shop(id)"),
            Map.entry("fk_shop_closure_shop", "shop_closure(shop_id)->shop(id)"),
            Map.entry("fk_shop_change_log_shop", "shop_change_log(shop_id)->shop(id)"),
            // 단일 FK: 계정(토큰 값) 7개 — 예약 등록자, 이력 수정자 2개, 연락 기록자, 약관 동의자, 문구 수정자(V6), 동의 이력 변경자(V7). platform_admin 1개
            Map.entry("fk_reservation_staff", "reservation(created_by_staff_id)->staff(id)"),
            Map.entry("fk_maintenance_record_revision_staff",
                "maintenance_record_revision(changed_by_staff_id)->staff(id)"),
            Map.entry("fk_reservation_revision_staff", "reservation_revision(changed_by_staff_id)->staff(id)"),
            Map.entry("fk_contact_log_staff", "contact_log(staff_id)->staff(id)"),
            Map.entry("fk_terms_agreement_staff", "terms_agreement(staff_id)->staff(id)"),
            Map.entry("fk_message_template_staff", "message_template(updated_by_staff_id)->staff(id)"),
            Map.entry("fk_customer_consent_history_staff", "customer_consent_history(changed_by_staff_id)->staff(id)"),
            Map.entry("fk_shop_platform_admin", "shop(created_by_admin_id)->platform_admin(id)"),
            // V8 재고 (#235): 재고 이동 기록자
            Map.entry("fk_stock_movement_staff", "stock_movement(staff_id)->staff(id)")));

        assertThat(expectedComposite).hasSize(17);
        assertThat(expectedSingle).hasSize(28);
        Map<String, String> expected = new TreeMap<>(expectedComposite);
        expected.putAll(expectedSingle);
        assertThat(actual).isEqualTo(expected);

        // UNIQUE 이름·칼럼 조합. (shop_id, id)는 복합 FK의 부모 키로 정확히 6개 테이블에 있다 (07 5.1, V2에서 maintenance_record 추가)
        List<Map<String, Object>> uniques = jdbc.queryForList(
            "SELECT tc.constraint_name AS name, tc.table_name AS tbl,"
                + " GROUP_CONCAT(k.column_name ORDER BY k.ordinal_position) AS cols"
                + " FROM information_schema.table_constraints tc"
                + " JOIN information_schema.key_column_usage k"
                + "   ON k.constraint_schema = tc.constraint_schema"
                + "  AND k.constraint_name = tc.constraint_name"
                + "  AND k.table_name = tc.table_name"
                + " WHERE tc.constraint_schema = DATABASE() AND tc.constraint_type = 'UNIQUE'"
                + " GROUP BY tc.constraint_name, tc.table_name");
        Map<String, String> actualUniques = new TreeMap<>();
        for (Map<String, Object> r : uniques) {
            actualUniques.put((String) r.get("name"), r.get("tbl") + "(" + r.get("cols") + ")");
        }
        assertThat(actualUniques).isEqualTo(new TreeMap<>(Map.ofEntries(
            Map.entry("uk_platform_admin_login_id", "platform_admin(login_id)"),
            Map.entry("uk_staff_login_id", "staff(login_id)"),
            Map.entry("uk_staff_shop_id_id", "staff(shop_id,id)"),
            Map.entry("uk_customer_shop_id_id", "customer(shop_id,id)"),
            Map.entry("uk_service_item_shop_id_code", "service_item(shop_id,code)"),
            Map.entry("uk_service_item_shop_id_id", "service_item(shop_id,id)"),
            Map.entry("uk_vehicle_shop_id_id", "vehicle(shop_id,id)"),
            Map.entry("uk_maintenance_record_shop_id_id", "maintenance_record(shop_id,id)"),
            Map.entry("uk_maintenance_record_revision_record_id_revision_no",
                "maintenance_record_revision(record_id,revision_no)"),
            Map.entry("uk_reservation_shop_id_id", "reservation(shop_id,id)"),
            Map.entry("uk_terms_agreement_shop_id_terms_version", "terms_agreement(shop_id,terms_version)"),
            Map.entry("uk_message_template_shop_id_type", "message_template(shop_id,type)"),
            Map.entry("uk_reservation_item_reservation_id_service_item_id",
                "reservation_item(reservation_id,service_item_id)"),
            // V8 재고 (#235)
            Map.entry("uk_part_shop_id_id", "part(shop_id,id)"),
            Map.entry("uk_part_shop_id_part_no", "part(shop_id,part_no)"),
            Map.entry("uk_maintenance_part_usage_shop_id_visit_key_part_id",
                "maintenance_part_usage(shop_id,visit_key,part_id)"),
            // V8 사업장정보 (#232)
            Map.entry("uk_shop_business_hours_shop_id_weekday", "shop_business_hours(shop_id,weekday)"),
            Map.entry("uk_shop_closure_shop_id_closure_date", "shop_closure(shop_id,closure_date)"),
            // V8 연락 연결 (#233): 연락 하나에 예약 하나 (NULL은 여러 개 가능), 복합 FK의 부모 키
            Map.entry("uk_reservation_contact_log_id", "reservation(contact_log_id)"),
            Map.entry("uk_contact_log_shop_id_id", "contact_log(shop_id,id)"),
            // V10 BRN 중복 금지: 빈 값은 brn_key NULL 이라 여러 개 허용
            Map.entry("uk_shop_brn_key", "shop(brn_key)"))));
        assertThat(actualUniques.values().stream().filter(v -> v.endsWith("(shop_id,id)")))
            .containsExactlyInAnyOrder("staff(shop_id,id)", "customer(shop_id,id)", "service_item(shop_id,id)",
                "vehicle(shop_id,id)", "maintenance_record(shop_id,id)", "reservation(shop_id,id)", "part(shop_id,id)",
                "contact_log(shop_id,id)");

        // 담당 정비사 복합 FK를 받치는 인덱스 (07 3.7·3.8, 6.1)
        assertThat(indexColumns("maintenance_record", "idx_maintenance_record_shop_id_staff_id"))
            .isEqualTo("shop_id,staff_id");
        assertThat(indexColumns("reservation", "idx_reservation_shop_id_assignee_staff_id_reserved_at"))
            .isEqualTo("shop_id,assignee_staff_id,reserved_at");
        assertThat(indexColumns("maintenance_record", "idx_maintenance_record_staff_id"))
            .as("단일 FK 시절 인덱스는 없어야 한다").isNull();

        // V2 이력 표 인덱스 (07 4.1·4.2, 회의 결정 1·3)
        assertThat(indexColumns("maintenance_record_revision", "idx_maintenance_record_revision_shop_id_record_id"))
            .isEqualTo("shop_id,record_id");
        assertThat(indexColumns("maintenance_record_revision", "idx_maintenance_record_revision_changed_by_staff_id"))
            .isEqualTo("changed_by_staff_id");
        assertThat(indexColumns("reservation_revision", "idx_reservation_revision_shop_id_reservation_id_created_at"))
            .isEqualTo("shop_id,reservation_id,created_at");
        assertThat(indexColumns("reservation_revision", "idx_reservation_revision_changed_by_staff_id"))
            .isEqualTo("changed_by_staff_id");

        // V3 인덱스 (07 4.3·4.4). terms_agreement의 shop_id FK 인덱스는 UNIQUE(shop_id, terms_version)가 겸한다
        assertThat(indexColumns("contact_log", "idx_contact_log_shop_id_customer_id_contacted_at"))
            .isEqualTo("shop_id,customer_id,contacted_at");
        assertThat(indexColumns("contact_log", "idx_contact_log_staff_id")).isEqualTo("staff_id");
        assertThat(indexColumns("terms_agreement", "idx_terms_agreement_staff_id")).isEqualTo("staff_id");
        assertThat(indexColumns("terms_agreement", "uk_terms_agreement_shop_id_terms_version"))
            .isEqualTo("shop_id,terms_version");

        // V6 인덱스 (#207). shop_id FK 인덱스는 UNIQUE(shop_id, type)가 겸한다
        assertThat(indexColumns("message_template", "uk_message_template_shop_id_type")).isEqualTo("shop_id,type");
        assertThat(indexColumns("message_template", "idx_message_template_updated_by_staff_id"))
            .isEqualTo("updated_by_staff_id");

        // V7 인덱스 (P2-B5, #210). 고객 복합 FK 인덱스이자 한 고객 이력 최신순 조회용, 직원 단일 FK 인덱스
        assertThat(indexColumns("customer_consent_history", "idx_customer_consent_history_shop_id_customer_id_changed_at"))
            .isEqualTo("shop_id,customer_id,changed_at");
        assertThat(indexColumns("customer_consent_history", "idx_customer_consent_history_changed_by_staff_id"))
            .isEqualTo("changed_by_staff_id");

        // V8 재고 인덱스 (#235). part의 shop_id FK 인덱스는 UNIQUE(shop_id, id)가 겸한다
        assertThat(indexColumns("part", "idx_part_shop_id_name")).isEqualTo("shop_id,name");
        assertThat(indexColumns("stock_movement", "idx_stock_movement_shop_id_part_id_created_at"))
            .isEqualTo("shop_id,part_id,created_at");
        assertThat(indexColumns("stock_movement", "idx_stock_movement_shop_id_vehicle_id")).isEqualTo("shop_id,vehicle_id");
        assertThat(indexColumns("stock_movement", "idx_stock_movement_staff_id")).isEqualTo("staff_id");
        assertThat(indexColumns("maintenance_part_usage", "idx_maintenance_part_usage_shop_id_part_id"))
            .isEqualTo("shop_id,part_id");
        assertThat(indexColumns("maintenance_part_usage", "idx_maintenance_part_usage_shop_id_vehicle_id"))
            .isEqualTo("shop_id,vehicle_id");
        // V8 사업장정보 인덱스 (#232). shop_id FK 인덱스는 UNIQUE 두 개와 이력 인덱스가 겸한다
        assertThat(indexColumns("shop_change_log", "idx_shop_change_log_shop_id_created_at")).isEqualTo("shop_id,created_at");
        // V8 연락 연결 (#233): 복합 FK 인덱스
        assertThat(indexColumns("reservation", "idx_reservation_shop_id_contact_log_id")).isEqualTo("shop_id,contact_log_id");
    }

    @Test
    @DisplayName("V1-3 A 정비소 고객을 가리키는 B 정비소 vehicle INSERT → 1452")
    void v1_3_vehicleCannotPointToOtherShopsCustomer() {
        assertRejected(FK_VIOLATION, VEHICLE_SQL, shopB, customerA, "56다7890", NOW, NOW);
    }

    @Test
    @DisplayName("V1-4 B 정비소 차량·항목·정비사로 A 정비소 maintenance_record·reservation INSERT → 1452, 같은 정비소는 성공")
    void v1_4_recordAndReservationCannotPointToOtherShopsParents() {
        // 양성 대조: 같은 정비소 부모로는 저장된다
        insert(RECORD_SQL, shopA, vehicleA, itemA, VISIT_KEY, TODAY, "REPLACE", "SHOP", staffA, NOW);

        assertRejected(FK_VIOLATION, RECORD_SQL, shopA, vehicleB, itemA, VISIT_KEY, TODAY, "REPLACE", "SHOP", staffA, NOW);
        assertRejected(FK_VIOLATION, RECORD_SQL, shopA, vehicleA, itemB, VISIT_KEY, TODAY, "REPLACE", "SHOP", staffA, NOW);
        assertRejected(FK_VIOLATION, RESERVATION_SQL,
            shopA, vehicleB, "2026-11-24 10:00:00", "RESERVED", staffA, staffA, NOW, NOW);
    }

    @Test
    @DisplayName("V1-4 담당 정비사: 같은 정비소 정비사는 저장, B 정비소 정비사 → 1452 (reservation·maintenance_record)")
    void v1_4_assigneeMustBelongToSameShop() {
        // 양성 대조: 같은 정비소의 다른 계정(정비사)을 담당으로 저장할 수 있다 (등록자 ≠ 담당, P0-나머지 모양)
        long reservation = insert(RESERVATION_SQL,
            shopA, vehicleA, "2026-11-24 10:00:00", "RESERVED", mechanicA, staffA, NOW, NOW);
        assertThat(jdbc.queryForMap(
            "SELECT shop_id, assignee_staff_id, created_by_staff_id FROM reservation WHERE id = ?", reservation))
            .containsEntry("shop_id", shopA)
            .containsEntry("assignee_staff_id", mechanicA)
            .containsEntry("created_by_staff_id", staffA);
        long record = insert(RECORD_SQL, shopA, vehicleA, itemA, VISIT_KEY, TODAY, "REPLACE", "SHOP", mechanicA, NOW);
        assertThat(jdbc.queryForMap("SELECT shop_id, staff_id FROM maintenance_record WHERE id = ?", record))
            .containsEntry("shop_id", shopA)
            .containsEntry("staff_id", mechanicA);

        // 다른 정비소 정비사를 담당으로 → 복합 FK가 막는다 (07 5.1, D-51·D-57)
        assertRejectedBy(FK_VIOLATION, "fk_reservation_assignee_staff", RESERVATION_SQL,
            shopA, vehicleA, "2026-11-24 11:00:00", "RESERVED", staffB, staffA, NOW, NOW);
        assertRejectedBy(FK_VIOLATION, "fk_maintenance_record_staff", RECORD_SQL,
            shopA, vehicleA, itemA, VISIT_KEY, TODAY, "REPLACE", "SHOP", staffB, NOW);
    }

    @Test
    @DisplayName("V1-4 보강: reservation.assignee_staff_id 필수 — 빼면 1364, NULL이면 1048")
    void v1_4_assigneeStaffIsRequired() {
        // 1364는 strict 모드에서만 오류다. 모드가 꺼져 있으면 이 검증이 의미 없으므로 먼저 확인한다
        assertThat(jdbc.queryForObject("SELECT @@SESSION.sql_mode", String.class)).contains("STRICT_TRANS_TABLES");

        assertThat(jdbc.queryForMap(
            "SELECT is_nullable, column_default, data_type FROM information_schema.columns"
                + " WHERE table_schema = DATABASE() AND table_name = 'reservation' AND column_name = 'assignee_staff_id'"))
            .containsEntry("is_nullable", "NO")
            .containsEntry("column_default", null)
            .containsEntry("data_type", "bigint");

        assertRejected(NO_DEFAULT_VALUE,
            "INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, created_by_staff_id, created_at, updated_at)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?)",
            shopA, vehicleA, "2026-11-24 12:00:00", "RESERVED", staffA, NOW, NOW);
        assertRejected(COLUMN_CANNOT_BE_NULL, RESERVATION_SQL,
            shopA, vehicleA, "2026-11-24 12:00:00", "RESERVED", null, staffA, NOW, NOW);
    }

    @Test
    @DisplayName("V1-5 B 정비소 예약·항목을 가리키는 A 정비소 reservation_item INSERT → 1452")
    void v1_5_reservationItemCannotPointToOtherShopsParents() {
        insert(RESERVATION_ITEM_SQL, shopA, reservationA, itemA, NOW); // 양성 대조

        assertRejected(FK_VIOLATION, RESERVATION_ITEM_SQL, shopA, reservationB, itemA, NOW);
        assertRejected(FK_VIOLATION, RESERVATION_ITEM_SQL, shopA, reservationA, itemB, NOW);
    }

    @Test
    @DisplayName("V1-6 reserved_at 10:15 / 10:30:15 INSERT → 3819 (CHECK)")
    void v1_6_reservedAtMustBeHalfHourWithZeroSeconds() {
        insert(RESERVATION_SQL, shopA, vehicleA, "2026-11-24 10:30:00", "RESERVED", staffA, staffA, NOW, NOW); // 양성 대조

        assertRejectedBy(CHECK_VIOLATION, "ck_reservation_reserved_at", RESERVATION_SQL,
            shopA, vehicleA, "2026-11-24 10:15:00", "RESERVED", staffA, staffA, NOW, NOW);
        assertRejectedBy(CHECK_VIOLATION, "ck_reservation_reserved_at", RESERVATION_SQL,
            shopA, vehicleA, "2026-11-24 10:30:15", "RESERVED", staffA, staffA, NOW, NOW);
    }

    @Test
    @DisplayName("V1-7 record_type = 'EXTERNAL' + source = 'SHOP' INSERT → 3819 (CHECK)")
    void v1_7_externalMustComeFromCustomerStatement() {
        // 양성 대조: 외부 ↔ 고객 진술, 나머지 ↔ SHOP
        insert(RECORD_SQL, shopA, vehicleA, itemA, VISIT_KEY, TODAY, "EXTERNAL", "CUSTOMER_STATEMENT", staffA, NOW);
        insert(RECORD_SQL, shopA, vehicleA, itemA, VISIT_KEY, TODAY, "INSPECT", "SHOP", staffA, NOW);

        assertRejected(CHECK_VIOLATION, RECORD_SQL,
            shopA, vehicleA, itemA, VISIT_KEY, TODAY, "EXTERNAL", "SHOP", staffA, NOW);
        // 반대 방향도 막힌다
        assertRejected(CHECK_VIOLATION, RECORD_SQL,
            shopA, vehicleA, itemA, VISIT_KEY, TODAY, "REPLACE", "CUSTOMER_STATEMENT", staffA, NOW);
    }

    @Test
    @DisplayName("V1-8 reservation.status = 'IN_PROGRESS'·'NO_SHOW' INSERT 성공 (V2), 허용 밖의 값은 3819 ck_reservation_status")
    void v1_8_inProgressAndNoShowAreAllowedInV2() {
        // 기존 3개(V1)와 V2가 더한 2개가 모두 저장된다. 30분 단위 시각(ck_reservation_reserved_at)을 상태마다 달리 쓴다
        List<String> statuses = List.of("RESERVED", "COMPLETED", "CANCELED", "IN_PROGRESS", "NO_SHOW");
        for (int i = 0; i < statuses.size(); i++) {
            String reservedAt = "2026-11-24 %02d:%02d:00".formatted(11 + i / 2, i % 2 * 30);
            insert(RESERVATION_SQL, shopA, vehicleA, reservedAt, statuses.get(i), staffA, staffA, NOW, NOW);
        }

        // 같은 행 모양에 허용 밖의 값이면 상태 CHECK가 막는다 (거부 이유를 ck_reservation_status로 좁힘)
        assertRejectedBy(CHECK_VIOLATION, "ck_reservation_status", RESERVATION_SQL,
            shopA, vehicleA, "2026-11-24 14:00:00", "DONE", staffA, staffA, NOW, NOW);
    }

    @Test
    @DisplayName("V1-9 같은 정비소 service_item.code 중복, 같은 예약에 같은 항목 두 번 → 1062 (UNIQUE)")
    void v1_9_uniqueConstraints() {
        // 양성 대조: 다른 정비소의 같은 code는 setUp에서 이미 저장됨 (itemA·itemB 모두 ENGINE_OIL)
        assertThat(jdbc.queryForObject(
            "SELECT COUNT(*) FROM service_item WHERE code = 'ENGINE_OIL' AND shop_id IN (?, ?)",
            Integer.class, shopA, shopB)).isEqualTo(2);

        assertRejected(DUPLICATE_KEY, SERVICE_ITEM_SQL, shopA, "ENGINE_OIL", "엔진오일2", 6, 10000, 7, NOW);

        insert(RESERVATION_ITEM_SQL, shopA, reservationA, itemA, NOW);
        assertRejected(DUPLICATE_KEY, RESERVATION_ITEM_SQL, shopA, reservationA, itemA, NOW);
    }

    @Test
    @DisplayName("V1-10 같은 정비소 같은 plate_number 차량 2대 → 성공 (중복 허용, POL-32)")
    void v1_10_duplicatePlateNumberIsAllowed() {
        insert(VEHICLE_SQL, shopA, customerA, "12가3456", NOW, NOW);

        assertThat(jdbc.queryForObject(
            "SELECT COUNT(*) FROM vehicle WHERE shop_id = ? AND plate_number = '12가3456'",
            Integer.class, shopA)).isEqualTo(2);
    }

    @Test
    @DisplayName("V1-12 V10까지의 표·칼럼·값이 있고(D-56 칼럼·취소 시각·문자 템플릿·동의 이력·재고·사업장정보·취소 사유·예약 칸 수·BRN 키 포함), 있어야 할 칼럼(assignee_staff_id 등)은 있음")
    void v1_12_noLaterStageColumnsOrValues() {
        Map<String, List<String>> expectedColumns = Map.ofEntries(
            Map.entry("platform_admin", List.of("id", "login_id", "password_hash", "name", "created_at")),
            // V2: shop에 사업자등록번호(brn)·정비소 주소
            Map.entry("shop", List.of("id", "name", "phone", "status", "created_by_admin_id", "created_at",
                "brn", "shop_address",
                // V8 사업장정보 (#232): 대표자·version 두 개·운영시간 적용 시작일·필수정보 완료 시각
                "owner_name", "owner_phone", "profile_version", "hours_version", "hours_effective_from", "profile_completed_at",
                // V10 BRN 중복 금지의 DB 보장 (생성 칼럼)
                "brn_key")),
            Map.entry("staff", List.of("id", "shop_id", "login_id", "password_hash", "name", "role",
                "password_change_required", "created_at", "active")),
            // V2: customer·vehicle에 version
            // V4 (D-56): status · anonymized_at
            Map.entry("customer", List.of("id", "shop_id", "name", "phone", "consent", "created_at", "updated_at",
                "version", "status", "anonymized_at")),
            Map.entry("service_item", List.of("id", "shop_id", "code", "name", "cycle_months", "cycle_km", "active",
                "sort_order", "created_at")),
            // V4 (D-56): active
            Map.entry("vehicle", List.of("id", "shop_id", "customer_id", "plate_number", "model", "model_year",
                "latest_mileage", "created_at", "updated_at", "version", "active")),
            // V2: inspect_result · version · updated_at (V2 ALTER 순서)
            Map.entry("maintenance_record", List.of("id", "shop_id", "vehicle_id", "service_item_id", "visit_key",
                "record_date", "mileage", "record_type", "source", "staff_id", "memo", "created_at",
                "inspect_result", "version", "updated_at")),
            // V5 (#224): canceled_at
            Map.entry("reservation", List.of("id", "shop_id", "vehicle_id", "reserved_at", "status", "purpose_other",
                "purpose_memo", "assignee_staff_id", "created_by_staff_id", "version", "created_at", "updated_at",
                "canceled_at",
                // V8 (#233): 취소 사유·연락 연결
                "cancel_reason", "contact_log_id",
                // V9 (#264): 예약 칸 수
                "slot_count")),
            Map.entry("reservation_item", List.of("id", "shop_id", "reservation_id", "service_item_id", "created_at")),
            // V2 이력 표 (07 4.1·4.2)
            Map.entry("maintenance_record_revision", List.of("id", "shop_id", "record_id", "revision_no",
                "changed_by_staff_id", "reason", "prev_record_date", "prev_mileage", "prev_record_type",
                "prev_service_item_id", "prev_inspect_result", "prev_memo", "prev_staff_id", "created_at")),
            Map.entry("reservation_revision", List.of("id", "shop_id", "reservation_id", "kind",
                "changed_by_staff_id", "reason", "prev_status", "new_status", "prev_memo", "new_memo",
                "prev_assignee_id", "new_assignee_id", "created_at")),
            // V3 (07 4.3·4.4)
            Map.entry("contact_log", List.of("id", "shop_id", "customer_id", "result", "memo", "contacted_at",
                "staff_id", "created_at")),
            Map.entry("terms_agreement", List.of("id", "shop_id", "staff_id", "terms_version", "accepted_at",
                "created_at")),
            // V6 (#207)
            Map.entry("message_template", List.of("id", "shop_id", "type", "body", "version", "updated_by_staff_id",
                "created_at", "updated_at")),
            // V7 (P2-B5, #210)
            Map.entry("customer_consent_history", List.of("id", "shop_id", "customer_id", "consent", "changed_at",
                "changed_by_staff_id", "source")),
            // V8 재고 (#235) — 금액 칼럼 없음(#315 ②)
            Map.entry("part", List.of("id", "shop_id", "part_no", "name", "category", "manufacturer", "spec", "unit",
                "current_quantity", "safety_quantity", "location", "supplier_name", "last_in_at", "last_used_at", "active",
                "version", "created_at", "updated_at")),
            Map.entry("stock_movement", List.of("id", "shop_id", "part_id", "type", "delta", "before_quantity",
                "after_quantity", "staff_id", "vehicle_id", "visit_key", "memo", "created_at")),
            Map.entry("maintenance_part_usage", List.of("id", "shop_id", "vehicle_id", "visit_key", "part_id", "quantity",
                "source", "created_at", "updated_at")),
            // V8 사업장정보 (#232)
            Map.entry("shop_business_hours", List.of("id", "shop_id", "weekday", "closed", "open_time", "close_time",
                "break_start", "break_end", "created_at", "updated_at")),
            Map.entry("shop_closure", List.of("id", "shop_id", "closure_date", "reason", "created_at")),
            Map.entry("shop_change_log", List.of("id", "shop_id", "actor_type", "actor_id", "field", "before_value",
                "after_value", "created_at")));

        // 1) 칼럼 목록 전체가 07 3장·4장(V1 + V2)과 같다
        for (String table : TABLES) {
            assertThat(columnsOf(table)).as("columns of %s", table).isEqualTo(expectedColumns.get(table));
        }

        // 2) 반드시 있어야 할 칼럼 (V1에 들어간 D-51·D-57 담당 정비사)
        Map<String, List<String>> mustExist = Map.of(
            "reservation", List.of("assignee_staff_id", "created_by_staff_id"),
            "maintenance_record", List.of("staff_id"));
        mustExist.forEach((table, columns) ->
            assertThat(columnsOf(table)).as("must exist in %s", table).containsAll(columns));

        // 3) D-56 칼럼은 V4에서 들어왔다 (07 3.4·3.5, 위 칼럼 목록과 아래 V4 테스트에서 확인). 더 이후 단계의 칼럼은 아직 없다

        // 4) 예약 상태 CHECK: V2에서 IN_PROGRESS·NO_SHOW가 더해졌다 (같은 이름으로 다시 만듦)
        assertThat(checkClause("ck_reservation_status"))
            .contains("RESERVED", "COMPLETED", "CANCELED", "IN_PROGRESS", "NO_SHOW");

        // 5) V2 CHECK 이름 (회의 결정 5): 점검 결과 값, 점검 결과는 INSPECT일 때만, 예약 이력 kind
        assertThat(checkClause("ck_maintenance_record_inspect_result")).contains("GOOD", "CAUTION");
        assertThat(checkClause("ck_maintenance_record_inspect_result_record_type")).contains("INSPECT");
        assertThat(checkClause("ck_reservation_revision_kind")).contains("STATUS", "MEMO", "ASSIGNEE");

        // 6) V3 CHECK: 연락 결과 6개 값
        assertThat(checkClause("ck_contact_log_result"))
            .contains("RESERVED", "ABSENT", "ALREADY_DONE", "CONTACTED", "WRONG_NUMBER", "REFUSED");

        // 7) V4 CHECK (07 3.4): 고객 상태 3개 값, 익명화 상태와 익명화 시각을 묶는 CHECK
        assertThat(checkClause("ck_customer_status")).contains("ACTIVE", "INACTIVE", "ANONYMIZED");
        assertThat(checkClause("ck_customer_status_anonymized_at")).contains("ANONYMIZED", "anonymized_at");

        // 8) V5 CHECK (#224): 취소 시각은 CANCELED 예약에만
        assertThat(checkClause("ck_reservation_canceled_at_status")).contains("canceled_at", "CANCELED");

        // 9) V6 CHECK (#207): 문자 템플릿 유형은 지금 CYCLE 하나
        assertThat(checkClause("ck_message_template_type")).contains("type", "CYCLE");

        // 10) V7 CHECK (#210): 동의 이력 출처 3개 값
        assertThat(checkClause("ck_customer_consent_history_source")).contains("REGISTER", "UPDATE", "ANONYMIZE");

        // 11) V8 재고 CHECK (#235): 분류 8개·단위 2개·이동 유형 8개·사용 출처 3개 (값 거부는 v8_inventoryRules)
        assertThat(checkClause("ck_part_category")).contains("OIL", "FILTER", "BRAKE", "ELECTRIC", "IGNITION", "TIRE",
            "CONSUMABLE", "ETC");
        assertThat(checkClause("ck_part_unit")).contains("EA", "L");
        assertThat(checkClause("ck_stock_movement_type")).contains("INITIAL", "MAINTENANCE_OUT", "MAINTENANCE_CORRECTION");
        assertThat(checkClause("ck_maintenance_part_usage_source")).contains("STOCK", "EXTERNAL", "CUSTOMER");
        // 12) V8 사업장정보 CHECK (#232): 요일 값, 휴무·시각 규칙, 30분 단위, 이력 actor 종류
        assertThat(checkClause("ck_shop_business_hours_weekday")).contains("MONDAY", "SUNDAY");
        assertThat(checkClause("ck_shop_business_hours_times")).contains("closed", "break_start");
        assertThat(checkClause("ck_shop_business_hours_half_hour")).contains("open_time", "break_end");
        assertThat(checkClause("ck_shop_business_hours_range")).contains("open_time", "break_end", "23:30:00");
        assertThat(checkClause("ck_shop_change_log_actor_type")).contains("STAFF", "ADMIN");
        // 13) V8 취소 사유 CHECK (#233): CANCELED 예약에만, 5개 값
        assertThat(checkClause("ck_reservation_cancel_reason")).contains("cancel_reason", "CANCELED",
            "CUSTOMER_SCHEDULE", "DONE_ELSEWHERE", "NOT_NEEDED", "SHOP_SCHEDULE", "OTHER");
        // 14) V9 예약 칸 수 CHECK (#264): 1~4 (값 거부는 v9_slotCountRules)
        assertThat(checkClause("ck_reservation_slot_count")).contains("slot_count", "1", "4");
    }

    @Test
    @DisplayName("V1-13 created_at·updated_at을 빼고 INSERT → 1364, SHOW CREATE TABLE에 DEFAULT·ON UPDATE 없음")
    void v1_13_timestampsHaveNoDatabaseDefault() {
        // 1364는 strict 모드에서만 오류다. 모드가 꺼져 있으면 이 검증이 의미 없으므로 먼저 확인한다
        assertThat(jdbc.queryForObject("SELECT @@SESSION.sql_mode", String.class)).contains("STRICT_TRANS_TABLES");

        insert("INSERT INTO customer (shop_id, name, phone, created_at, updated_at) VALUES (?, ?, ?, ?, ?)",
            shopA, "양성 대조", "010-0000-0003", NOW, NOW);
        assertRejected(NO_DEFAULT_VALUE,
            "INSERT INTO customer (shop_id, name, phone, updated_at) VALUES (?, ?, ?, ?)",
            shopA, "생성 시각 없음", "010-0000-0004", NOW);
        assertRejected(NO_DEFAULT_VALUE,
            "INSERT INTO customer (shop_id, name, phone, created_at) VALUES (?, ?, ?, ?)",
            shopA, "수정 시각 없음", "010-0000-0005", NOW);
        assertRejected(NO_DEFAULT_VALUE,
            "INSERT INTO shop (name, phone) VALUES (?, ?)", "생성 시각 없음", "02-0000-0009");

        int timestampColumns = 0;
        for (String table : TABLES) {
            String ddl = jdbc.queryForObject("SHOW CREATE TABLE " + table, (rs, i) -> rs.getString(2));
            for (String line : ddl.split("\n")) {
                String trimmed = line.trim();
                if (trimmed.startsWith("`created_at`") || trimmed.startsWith("`updated_at`")) {
                    timestampColumns++;
                    // 기대 모양: `created_at` datetime NOT NULL,  (DEFAULT · ON UPDATE 없음)
                    assertThat(trimmed).as("%s: %s", table, trimmed)
                        .matches("`(created|updated)_at` datetime NOT NULL,?")
                        .doesNotContainIgnoringCase("DEFAULT")
                        .doesNotContainIgnoringCase("ON UPDATE");
                }
            }
        }
        // created_at 20개(표 21개 중 동의 이력(V7)은 변경 시각 changed_at만 있어 제외) + updated_at 8개 (customer · vehicle · reservation ·
        // maintenance_record(V2) · message_template(V6) · part · maintenance_part_usage · shop_business_hours(V8)). stock_movement·shop_closure·
        // shop_change_log는 추가만 하는 기록이라 updated_at이 없다
        assertThat(timestampColumns).isEqualTo(28);
    }

    // ---------- V8 사업장정보 (P2-E1, #232) 제약의 거부 사례 ----------
    // 올바른 값이 먼저 성공하고, 값 하나만 틀리게 한다. 서버가 먼저 검증하므로 CHECK·UNIQUE는 마지막 방어선이다.

    private static final String HOURS_SQL =
        "INSERT INTO shop_business_hours (shop_id, weekday, closed, open_time, close_time, break_start, break_end,"
            + " created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, '" + NOW + "', '" + NOW + "')";
    private static final String CLOSURE_SQL =
        "INSERT INTO shop_closure (shop_id, closure_date, reason, created_at) VALUES (?, ?, ?, '" + NOW + "')";

    @Test
    @DisplayName("V8 shop_business_hours: 요일 값·시각 순서·휴게 범위·30분 단위·하루 안(00:00~23:30)·휴무면 시각 없음은 3819, 같은 요일 두 행은 1062")
    void v8_businessHoursRules() {
        insert(HOURS_SQL, shopA, "MONDAY", false, "09:00:00", "18:00:00", "12:00:00", "13:00:00");
        insert(HOURS_SQL, shopA, "SUNDAY", true, null, null, null, null);
        // 같은 요일을 다른 정비소는 쓸 수 있다
        insert(HOURS_SQL, shopB, "MONDAY", false, "10:00:00", "19:00:00", null, null);

        assertRejectedBy(CHECK_VIOLATION, "ck_shop_business_hours_weekday",
            HOURS_SQL, shopA, "HOLIDAY", true, null, null, null, null);
        assertRejectedBy(CHECK_VIOLATION, "ck_shop_business_hours_times",
            HOURS_SQL, shopA, "TUESDAY", false, "18:00:00", "09:00:00", null, null);
        assertRejectedBy(CHECK_VIOLATION, "ck_shop_business_hours_times",
            HOURS_SQL, shopA, "TUESDAY", false, "09:00:00", "18:00:00", "12:00:00", null);
        assertRejectedBy(CHECK_VIOLATION, "ck_shop_business_hours_times",
            HOURS_SQL, shopA, "TUESDAY", false, "09:00:00", "18:00:00", "08:00:00", "10:00:00");
        assertRejectedBy(CHECK_VIOLATION, "ck_shop_business_hours_times",
            HOURS_SQL, shopA, "TUESDAY", true, "09:00:00", "18:00:00", null, null);
        assertRejectedBy(CHECK_VIOLATION, "ck_shop_business_hours_half_hour",
            HOURS_SQL, shopA, "TUESDAY", false, "09:15:00", "18:00:00", null, null);
        // 하루 안(00:00 ~ 23:30)만: 경계 값은 저장되고, 24:00·음수·하루 넘김은 막는다
        insert(HOURS_SQL, shopA, "WEDNESDAY", false, "00:00:00", "23:30:00", null, null);
        assertRejectedBy(CHECK_VIOLATION, "ck_shop_business_hours_range",
            HOURS_SQL, shopA, "TUESDAY", false, "09:00:00", "24:00:00", null, null);
        assertRejectedBy(CHECK_VIOLATION, "ck_shop_business_hours_range",
            HOURS_SQL, shopA, "TUESDAY", false, "-01:00:00", "18:00:00", null, null);
        assertRejectedBy(CHECK_VIOLATION, "ck_shop_business_hours_range",
            HOURS_SQL, shopA, "TUESDAY", false, "09:00:00", "30:00:00", null, null);
        assertRejectedBy(DUPLICATE_KEY, "uk_shop_business_hours_shop_id_weekday",
            HOURS_SQL, shopA, "MONDAY", true, null, null, null, null);
    }

    @Test
    @DisplayName("V8 shop_closure 같은 정비소 같은 날짜 → 1062, shop_change_log actor_type 'X' → 3819, 없는 정비소 → 1452")
    void v8_closureAndChangeLogRules() {
        insert(CLOSURE_SQL, shopA, "2026-12-25", "정기 점검");
        insert(CLOSURE_SQL, shopB, "2026-12-25", null);
        assertRejectedBy(DUPLICATE_KEY, "uk_shop_closure_shop_id_closure_date", CLOSURE_SQL, shopA, "2026-12-25", null);
        assertRejectedBy(FK_VIOLATION, "fk_shop_closure_shop", CLOSURE_SQL, 999_999_999L, "2026-12-26", null);

        String logSql = "INSERT INTO shop_change_log (shop_id, actor_type, actor_id, field, before_value, after_value, created_at)"
            + " VALUES (?, ?, ?, ?, ?, ?, '" + NOW + "')";
        insert(logSql, shopA, "STAFF", staffA, "ownerName", null, "박사장");
        insert(logSql, shopA, "ADMIN", 1L, "brn", "", "1234567890");
        assertRejectedBy(CHECK_VIOLATION, "ck_shop_change_log_actor_type", logSql, shopA, "X", staffA, "name", "a", "b");
    }

    // ---------- V8 취소 사유·연락 연결 (P2-E2 3단계, #233) 제약의 거부 사례 ----------

    @Test
    @DisplayName("V8 reservation.cancel_reason: 취소 아닌 예약에 사유·모르는 값은 3819, 취소 예약에 5개 값·NULL은 저장")
    void v8_cancelReasonRules() {
        String canceledSql = "INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, assignee_staff_id,"
            + " created_by_staff_id, created_at, updated_at, canceled_at, cancel_reason)"
            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        // 양성 대조: 취소 예약은 5개 값 모두, 그리고 미입력(NULL)도 저장된다
        List<String> reasons = List.of("CUSTOMER_SCHEDULE", "DONE_ELSEWHERE", "NOT_NEEDED", "SHOP_SCHEDULE", "OTHER");
        for (int i = 0; i < reasons.size(); i++) {
            insert(canceledSql, shopA, vehicleA, "2026-11-26 1" + i + ":00:00", "CANCELED", staffA, staffA, NOW, NOW,
                NOW, reasons.get(i));
        }
        insert(canceledSql, shopA, vehicleA, "2026-11-26 15:00:00", "CANCELED", staffA, staffA, NOW, NOW, NOW, null);

        // 취소가 아닌 예약에 사유가 있으면 막는다 (INSERT·UPDATE)
        for (String status : List.of("RESERVED", "IN_PROGRESS", "COMPLETED", "NO_SHOW")) {
            assertRejectedBy(CHECK_VIOLATION, "ck_reservation_cancel_reason", canceledSql,
                shopA, vehicleA, "2026-11-27 10:00:00", status, staffA, staffA, NOW, NOW, null, "OTHER");
        }
        assertRejectedBy(CHECK_VIOLATION, "ck_reservation_cancel_reason",
            "UPDATE reservation SET cancel_reason = 'OTHER' WHERE id = ?", reservationA);
        // 모르는 값은 취소 예약이어도 막는다
        assertRejectedBy(CHECK_VIOLATION, "ck_reservation_cancel_reason", canceledSql,
            shopA, vehicleA, "2026-11-27 10:30:00", "CANCELED", staffA, staffA, NOW, NOW, NOW, "BAD");
    }

    // ---------- V9 예약 칸 수 (#264) ----------

    @Test
    @DisplayName("V9 reservation.slot_count: TINYINT NOT NULL 기본값 1, 안 주면 1·1~4는 저장, 0·5는 3819 ck_reservation_slot_count, NULL은 1048")
    void v9_slotCountRules() {
        assertThat(jdbc.queryForMap(
            "SELECT is_nullable, column_default, data_type FROM information_schema.columns"
                + " WHERE table_schema = DATABASE() AND table_name = 'reservation' AND column_name = 'slot_count'"))
            .containsEntry("is_nullable", "NO")
            .containsEntry("column_default", "1")
            .containsEntry("data_type", "tinyint");

        // 기존 모양 그대로 넣으면(칸 수 생략) 1이 들어간다 — 이미 있던 예약도 1
        assertThat(jdbc.queryForObject("SELECT slot_count FROM reservation WHERE id = ?", Integer.class, reservationA))
            .isEqualTo(1);

        String sql = "INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, assignee_staff_id,"
            + " created_by_staff_id, created_at, updated_at, slot_count) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)";
        for (int count = 1; count <= 4; count++) {
            long id = insert(sql, shopA, vehicleA, "2026-12-0" + count + " 10:00:00", "RESERVED", staffA, staffA,
                NOW, NOW, count);
            assertThat(jdbc.queryForObject("SELECT slot_count FROM reservation WHERE id = ?", Integer.class, id))
                .isEqualTo(count);
        }
        for (int bad : new int[] {0, 5}) {
            assertRejectedBy(CHECK_VIOLATION, "ck_reservation_slot_count", sql,
                shopA, vehicleA, "2026-12-10 10:00:00", "RESERVED", staffA, staffA, NOW, NOW, bad);
        }
        assertRejectedBy(CHECK_VIOLATION, "ck_reservation_slot_count",
            "UPDATE reservation SET slot_count = 5 WHERE id = ?", reservationA);
        assertRejected(COLUMN_CANNOT_BE_NULL, sql,
            shopA, vehicleA, "2026-12-10 11:00:00", "RESERVED", staffA, staffA, NOW, NOW, null);
    }

    @Test
    @DisplayName("V8 reservation.contact_log_id: 같은 연락 두 번 1062, 없는 연락·다른 정비소 연락 1452, 같은 정비소 연락은 저장")
    void v8_contactLinkRules() {
        long contactA = insert(CONTACT_LOG_SQL, shopA, customerA, "RESERVED", null, NOW, staffA);
        long contactB = insert(CONTACT_LOG_SQL, shopB, customerB, "RESERVED", null, NOW, staffB);
        String linkedSql = "INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, assignee_staff_id,"
            + " created_by_staff_id, created_at, updated_at, contact_log_id) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)";

        // 양성 대조: 같은 정비소 연락으로 저장되고, 연락 없는 예약(NULL)은 여러 개여도 된다
        insert(linkedSql, shopA, vehicleA, "2026-11-28 10:00:00", "RESERVED", staffA, staffA, NOW, NOW, contactA);
        insert(linkedSql, shopA, vehicleA, "2026-11-28 10:30:00", "RESERVED", staffA, staffA, NOW, NOW, null);
        insert(linkedSql, shopA, vehicleA, "2026-11-28 11:00:00", "RESERVED", staffA, staffA, NOW, NOW, null);

        // 같은 연락에 두 번째 예약
        assertRejectedBy(DUPLICATE_KEY, "uk_reservation_contact_log_id", linkedSql,
            shopA, vehicleA, "2026-11-28 11:30:00", "RESERVED", staffA, staffA, NOW, NOW, contactA);
        // 없는 연락
        assertRejectedBy(FK_VIOLATION, "fk_reservation_contact_log", linkedSql,
            shopA, vehicleA, "2026-11-28 12:00:00", "RESERVED", staffA, staffA, NOW, NOW, 999_999_999L);
        // 다른 정비소 연락 (복합 FK가 막는다, 07 5.1)
        assertRejectedBy(FK_VIOLATION, "fk_reservation_contact_log", linkedSql,
            shopA, vehicleA, "2026-11-28 12:30:00", "RESERVED", staffA, staffA, NOW, NOW, contactB);
        assertRejectedBy(FK_VIOLATION, "fk_reservation_contact_log",
            "UPDATE reservation SET contact_log_id = ? WHERE id = ?", contactB, reservationA);
    }

    // ---------- V10 shop.brn UNIQUE (chagok-docs#349) ----------

    @Test
    @DisplayName("V10 shop.brn: 같은 번호 두 번째 정비소는 1062 uk_shop_brn_key, 빈 값 '' 은 여러 개 가능, 다른 번호는 저장, 같은 행의 수정은 가능")
    void v10_brnUniqueRules() {
        String sql = "INSERT INTO shop (name, phone, brn, shop_address, created_at) VALUES (?, ?, ?, ?, ?)";
        // 양성 대조: setUp 의 두 정비소는 둘 다 brn '' 인데 이미 저장돼 있다. 빈 값은 더 있어도 된다
        insert(sql, "V10 빈 값 C", "02-0000-0011", "", "", NOW);
        insert(sql, "V10 빈 값 D", "02-0000-0012", "", "", NOW);
        long first = insert(sql, "V10 번호 E", "02-0000-0013", "1234567890", "", NOW);
        insert(sql, "V10 번호 F", "02-0000-0014", "1234567891", "", NOW);

        assertThat(jdbc.queryForObject("SELECT brn_key FROM shop WHERE id = ?", String.class, first))
            .isEqualTo("1234567890");
        assertThat(jdbc.queryForObject("SELECT brn_key FROM shop WHERE id = ?", String.class, shopA)).isNull();

        // 같은 번호
        assertRejectedBy(DUPLICATE_KEY, "uk_shop_brn_key", sql, "V10 중복 G", "02-0000-0015", "1234567890", "", NOW);
        assertRejectedBy(DUPLICATE_KEY, "uk_shop_brn_key",
            "UPDATE shop SET brn = ? WHERE id = ?", "1234567890", shopA);
        // 자기 번호를 그대로 두는 저장은 막지 않는다
        jdbc.update("UPDATE shop SET brn = ? WHERE id = ?", "1234567890", first);
        // 번호를 비우면(빈 값) 다시 여러 개 허용 상태가 된다
        jdbc.update("UPDATE shop SET brn = '' WHERE id = ?", first);
        assertThat(jdbc.queryForObject("SELECT brn_key FROM shop WHERE id = ?", String.class, first)).isNull();
    }

    @Test
    @DisplayName("같은 DB 재실행: 기동 때 적용된 DB에 Flyway를 다시 돌리면 validate 통과, 실행 0건, 남은 마이그레이션 없음")
    void flywayRerunIsUpToDate() {
        // 이 테스트 DB는 컨텍스트 기동 때 V1~V10이 이미 적용된 상태다(V1-1). 앱과 같은 설정(Spring의 Flyway 빈)으로 다시 돌린다
        flyway.validate();
        assertThat(flyway.migrate().migrationsExecuted).isZero();
        assertThat(flyway.info().pending()).isEmpty();
        assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("10");
    }

    @Test
    @DisplayName("V8 shop 새 칼럼: 기존 INSERT 모양 그대로 저장되고 대표자·완료 시각은 NULL, version 두 개는 0 (값을 지어내지 않음)")
    void v8_shopNewColumnsDefault() {
        Map<String, Object> row = jdbc.queryForMap(
            "SELECT owner_name, owner_phone, profile_version, hours_version, hours_effective_from, profile_completed_at"
                + " FROM shop WHERE id = ?", shopA);
        assertThat(row.get("owner_name")).isNull();
        assertThat(row.get("owner_phone")).isNull();
        assertThat(((Number) row.get("profile_version")).intValue()).isZero();
        assertThat(((Number) row.get("hours_version")).intValue()).isZero();
        assertThat(row.get("hours_effective_from")).isNull();
        assertThat(row.get("profile_completed_at")).isNull();
    }

    // ---------- V2 새 제약의 거부 사례 (chagok-backend#31) ----------
    // 이름·칼럼 존재(V1-2·V1-12)만이 아니라, 실제로 잘못된 값을 막는지 본다. 올바른 값이 먼저 성공하고, 값 하나만 틀리게 한다.

    private static final String INSPECT_RECORD_SQL =
        "INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date,"
            + " record_type, source, staff_id, inspect_result, created_at, updated_at)"
            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, '" + NOW + "', '" + NOW + "')";
    private static final String RECORD_REVISION_SQL =
        "INSERT INTO maintenance_record_revision (shop_id, record_id, revision_no, changed_by_staff_id,"
            + " prev_record_date, prev_record_type, prev_service_item_id, prev_staff_id, created_at)"
            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, '" + NOW + "')";
    // 인자 순서: shop_id, reservation_id, kind, changed_by_staff_id, prev_status, new_status, prev_assignee_id, new_assignee_id
    private static final String RESERVATION_REVISION_SQL =
        "INSERT INTO reservation_revision (shop_id, reservation_id, kind, changed_by_staff_id,"
            + " prev_status, new_status, prev_assignee_id, new_assignee_id, created_at)"
            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, '" + NOW + "')";

    @Test
    @DisplayName("V2 inspect_result: 'BAD' → 3819, REPLACE에 'GOOD' → 3819 (INSPECT에 GOOD·CAUTION은 성공)")
    void v2_inspectResultRejectsBadValueAndNonInspectRecord() {
        // 양성 대조
        insert(INSPECT_RECORD_SQL, shopA, vehicleA, itemA, VISIT_KEY, TODAY, "INSPECT", "SHOP", staffA, "GOOD");
        insert(INSPECT_RECORD_SQL, shopA, vehicleA, itemA, VISIT_KEY, TODAY, "INSPECT", "SHOP", staffA, "CAUTION");
        insert(INSPECT_RECORD_SQL, shopA, vehicleA, itemA, VISIT_KEY, TODAY, "REPLACE", "SHOP", staffA, null);

        assertRejectedBy(CHECK_VIOLATION, "ck_maintenance_record_inspect_result", INSPECT_RECORD_SQL,
            shopA, vehicleA, itemA, VISIT_KEY, TODAY, "INSPECT", "SHOP", staffA, "BAD");
        assertRejectedBy(CHECK_VIOLATION, "ck_maintenance_record_inspect_result_record_type", INSPECT_RECORD_SQL,
            shopA, vehicleA, itemA, VISIT_KEY, TODAY, "REPLACE", "SHOP", staffA, "GOOD");
    }

    @Test
    @DisplayName("V2 reservation_revision: kind 'X' → 3819, STATUS인데 상태 NULL → 3819, ASSIGNEE인데 담당 NULL → 3819")
    void v2_reservationRevisionKindRules() {
        // 양성 대조: STATUS는 이전·이후 상태, ASSIGNEE는 이전·이후 담당, MEMO는 상태·담당이 NULL이어도 된다
        insert(RESERVATION_REVISION_SQL, shopA, reservationA, "STATUS", staffA, "RESERVED", "IN_PROGRESS", null, null);
        insert(RESERVATION_REVISION_SQL, shopA, reservationA, "ASSIGNEE", staffA, null, null, staffA, mechanicA);
        insert(RESERVATION_REVISION_SQL, shopA, reservationA, "MEMO", staffA, null, null, null, null);

        assertRejectedBy(CHECK_VIOLATION, "ck_reservation_revision_kind", RESERVATION_REVISION_SQL,
            shopA, reservationA, "X", staffA, null, null, null, null);
        assertRejectedBy(CHECK_VIOLATION, "ck_reservation_revision_kind_status", RESERVATION_REVISION_SQL,
            shopA, reservationA, "STATUS", staffA, null, "IN_PROGRESS", null, null);
        assertRejectedBy(CHECK_VIOLATION, "ck_reservation_revision_kind_status", RESERVATION_REVISION_SQL,
            shopA, reservationA, "STATUS", staffA, "RESERVED", null, null, null);
        assertRejectedBy(CHECK_VIOLATION, "ck_reservation_revision_kind_assignee", RESERVATION_REVISION_SQL,
            shopA, reservationA, "ASSIGNEE", staffA, null, null, staffA, null);
        assertRejectedBy(CHECK_VIOLATION, "ck_reservation_revision_kind_assignee", RESERVATION_REVISION_SQL,
            shopA, reservationA, "ASSIGNEE", staffA, null, null, null, mechanicA);
    }

    @Test
    @DisplayName("V2 이력 표: A 정비소 이력이 B 정비소 기록·예약을 가리키면 → 1452 (같은 정비소는 성공)")
    void v2_revisionCannotPointToOtherShopsParent() {
        long recordA = insert(RECORD_SQL, shopA, vehicleA, itemA, VISIT_KEY, TODAY, "REPLACE", "SHOP", staffA, NOW);
        long recordB = insert(RECORD_SQL, shopB, vehicleB, itemB, VISIT_KEY, TODAY, "REPLACE", "SHOP", staffB, NOW);

        // 양성 대조
        insert(RECORD_REVISION_SQL, shopA, recordA, 1, staffA, TODAY, "REPLACE", itemA, staffA);
        insert(RESERVATION_REVISION_SQL, shopA, reservationA, "MEMO", staffA, null, null, null, null);

        assertRejectedBy(FK_VIOLATION, "fk_maintenance_record_revision_maintenance_record", RECORD_REVISION_SQL,
            shopA, recordB, 1, staffA, TODAY, "REPLACE", itemA, staffA);
        assertRejectedBy(FK_VIOLATION, "fk_reservation_revision_reservation", RESERVATION_REVISION_SQL,
            shopA, reservationB, "MEMO", staffA, null, null, null, null);
    }

    @Test
    @DisplayName("V2 maintenance_record_revision: 같은 (record_id, revision_no) 두 번 → 1062 (다른 번호는 성공)")
    void v2_revisionNumberMustBeUniquePerRecord() {
        long recordA = insert(RECORD_SQL, shopA, vehicleA, itemA, VISIT_KEY, TODAY, "REPLACE", "SHOP", staffA, NOW);
        insert(RECORD_REVISION_SQL, shopA, recordA, 1, staffA, TODAY, "REPLACE", itemA, staffA); // 양성 대조
        insert(RECORD_REVISION_SQL, shopA, recordA, 2, staffA, TODAY, "REPLACE", itemA, staffA);

        // 중복 오류 메시지에는 '표이름.제약이름' 으로 나온다
        Throwable thrown = catchThrowable(() ->
            jdbc.update(RECORD_REVISION_SQL, shopA, recordA, 1, staffA, TODAY, "REPLACE", itemA, staffA));
        assertThat(thrown).as("duplicate (record_id, revision_no) should be rejected").isNotNull();
        assertThat(mysqlErrorCode(thrown)).isEqualTo(DUPLICATE_KEY);
        assertThat(mysqlMessage(thrown)).contains("uk_maintenance_record_revision_record_id_revision_no");
    }

    @Test
    @DisplayName("V2 maintenance_record.updated_at 없이 INSERT → 1364, version은 값을 안 줘도 0 (customer·vehicle·maintenance_record)")
    void v2_updatedAtRequiredAndVersionDefaultsToZero() {
        assertThat(jdbc.queryForObject("SELECT @@SESSION.sql_mode", String.class)).contains("STRICT_TRANS_TABLES");

        // 양성 대조: updated_at이 있으면 저장되고 version은 0
        long record = insert(RECORD_SQL, shopA, vehicleA, itemA, VISIT_KEY, TODAY, "REPLACE", "SHOP", staffA, NOW);
        Throwable noUpdatedAt = catchThrowable(() -> jdbc.update(
            "INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date,"
                + " record_type, source, staff_id, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
            shopA, vehicleA, itemA, VISIT_KEY, TODAY, "REPLACE", "SHOP", staffA, NOW));
        assertThat(noUpdatedAt).as("updated_at 없는 INSERT는 거부돼야 한다").isNotNull();
        assertThat(mysqlErrorCode(noUpdatedAt)).isEqualTo(NO_DEFAULT_VALUE);
        // 다른 칼럼이 아니라 updated_at 때문에 막힌 것인지 좁힌다
        assertThat(mysqlMessage(noUpdatedAt)).contains("updated_at");

        assertThat(jdbc.queryForObject("SELECT version FROM maintenance_record WHERE id = ?", Integer.class, record))
            .isZero();
        assertThat(jdbc.queryForObject("SELECT version FROM customer WHERE id = ?", Integer.class, customerA))
            .isZero();
        assertThat(jdbc.queryForObject("SELECT version FROM vehicle WHERE id = ?", Integer.class, vehicleA))
            .isZero();
    }

    @Test
    @DisplayName("V2 shop.brn·shop_address: 안 주면 '' (기존 코드 호환), 값을 주면 저장, NULL이면 → 1048")
    void v2_shopBrnAndAddressAreNotNullWithEmptyDefault() {
        // 기본값: 두 값 없이 INSERT하는 setUp의 shop은 ''로 채워진다
        assertThat(jdbc.queryForMap("SELECT brn, shop_address FROM shop WHERE id = ?", shopA))
            .containsEntry("brn", "")
            .containsEntry("shop_address", "");

        String sql = "INSERT INTO shop (name, phone, brn, shop_address, created_at) VALUES (?, ?, ?, ?, ?)";
        // 양성 대조: 값을 주면 그대로 저장된다
        long shop = insert(sql, "V2 검증 C", "02-0000-0003", "1234567890", "서울시 어딘가 1", NOW);
        assertThat(jdbc.queryForMap("SELECT brn, shop_address FROM shop WHERE id = ?", shop))
            .containsEntry("brn", "1234567890")
            .containsEntry("shop_address", "서울시 어딘가 1");

        // NULL은 막는다 (값이 실제로 있는지·형식은 서버 검증이 본다)
        assertRejected(COLUMN_CANNOT_BE_NULL, sql, "V2 검증 D", "02-0000-0004", null, "서울시 어딘가 2", NOW);
        assertRejected(COLUMN_CANNOT_BE_NULL, sql, "V2 검증 E", "02-0000-0005", "1234567890", null, NOW);
    }

    // ---------- V3 새 제약의 거부 사례 (chagok-backend#134) ----------

    private static final String CONTACT_LOG_SQL =
        "INSERT INTO contact_log (shop_id, customer_id, result, memo, contacted_at, staff_id, created_at)"
            + " VALUES (?, ?, ?, ?, ?, ?, '" + NOW + "')";
    private static final String TERMS_SQL =
        "INSERT INTO terms_agreement (shop_id, staff_id, terms_version, accepted_at, created_at)"
            + " VALUES (?, ?, ?, ?, '" + NOW + "')";

    @Test
    @DisplayName("V3 staff.active: 값 없이 INSERT하면 TRUE, 기존 행도 TRUE, NULL → 1048")
    void v3_staffActiveDefaultsToTrue() {
        // setUp에서 active 없이 넣은 계정이 활성이다 (기존 INSERT 코드가 깨지지 않음)
        assertThat(jdbc.queryForObject("SELECT active FROM staff WHERE id = ?", Boolean.class, staffA)).isTrue();
        assertThat(jdbc.queryForMap(
            "SELECT is_nullable, data_type FROM information_schema.columns"
                + " WHERE table_schema = DATABASE() AND table_name = 'staff' AND column_name = 'active'"))
            .containsEntry("is_nullable", "NO")
            .containsEntry("data_type", "tinyint");

        // 양성 대조: 비활성으로 저장할 수 있다
        jdbc.update("UPDATE staff SET active = FALSE WHERE id = ?", mechanicA);
        assertThat(jdbc.queryForObject("SELECT active FROM staff WHERE id = ?", Boolean.class, mechanicA)).isFalse();

        assertRejected(COLUMN_CANNOT_BE_NULL, "UPDATE staff SET active = NULL WHERE id = ?", staffA);
    }

    @Test
    @DisplayName("V3 contact_log: 결과 6개 값은 성공, 'X' → 3819, 다른 정비소 고객 → 1452, 필수 칼럼 NULL → 1048")
    void v3_contactLogRules() {
        // 양성 대조: 결과 6개 값 모두, 메모는 NULL 허용
        for (String result : List.of("RESERVED", "ABSENT", "ALREADY_DONE", "CONTACTED", "WRONG_NUMBER", "REFUSED")) {
            insert(CONTACT_LOG_SQL, shopA, customerA, result, null, NOW, staffA);
        }
        insert(CONTACT_LOG_SQL, shopA, customerA, "CONTACTED", "메모", NOW, mechanicA);

        assertRejectedBy(CHECK_VIOLATION, "ck_contact_log_result", CONTACT_LOG_SQL,
            shopA, customerA, "X", null, NOW, staffA);
        // 다른 정비소 고객을 가리키면 복합 FK가 막는다 (07 5.1)
        assertRejectedBy(FK_VIOLATION, "fk_contact_log_customer", CONTACT_LOG_SQL,
            shopA, customerB, "CONTACTED", null, NOW, staffA);
        assertRejectedBy(FK_VIOLATION, "fk_contact_log_customer", CONTACT_LOG_SQL,
            shopB, customerA, "CONTACTED", null, NOW, staffB);
        // 없는 계정은 단일 FK가 막는다
        assertRejectedBy(FK_VIOLATION, "fk_contact_log_staff", CONTACT_LOG_SQL,
            shopA, customerA, "CONTACTED", null, NOW, 999_999_999L);
        // 필수 칼럼
        assertRejected(COLUMN_CANNOT_BE_NULL, CONTACT_LOG_SQL, shopA, customerA, null, null, NOW, staffA);
        assertRejected(COLUMN_CANNOT_BE_NULL, CONTACT_LOG_SQL, shopA, customerA, "CONTACTED", null, null, staffA);
        // created_at에 DEFAULT 없음
        assertRejected(NO_DEFAULT_VALUE,
            "INSERT INTO contact_log (shop_id, customer_id, result, contacted_at, staff_id) VALUES (?, ?, ?, ?, ?)",
            shopA, customerA, "CONTACTED", NOW, staffA);
    }

    // ---------- V4 D-56 칼럼 (chagok-backend#153) ----------

    @Test
    @DisplayName("V4 customer.status·anonymized_at: 기본값 ACTIVE·NULL, 3개 값 성공, 목록 밖 값 → 3819, NULL → 1048")
    void v4_customerStatusAndAnonymizedAt() {
        // setUp에서 status 없이 넣은 고객이 ACTIVE다 (기존 INSERT 코드가 깨지지 않음)
        assertThat(jdbc.queryForObject("SELECT status FROM customer WHERE id = ?", String.class, customerA))
            .isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("SELECT anonymized_at FROM customer WHERE id = ?", Object.class, customerA))
            .isNull();
        assertThat(jdbc.queryForMap(
            "SELECT is_nullable, data_type, character_maximum_length FROM information_schema.columns"
                + " WHERE table_schema = DATABASE() AND table_name = 'customer' AND column_name = 'status'"))
            .containsEntry("is_nullable", "NO")
            .containsEntry("data_type", "varchar")
            .containsEntry("character_maximum_length", 20L);
        assertThat(jdbc.queryForMap(
            "SELECT is_nullable, data_type FROM information_schema.columns"
                + " WHERE table_schema = DATABASE() AND table_name = 'customer' AND column_name = 'anonymized_at'"))
            .containsEntry("is_nullable", "YES")
            .containsEntry("data_type", "datetime");

        // 양성 대조: 3개 값이 모두 저장된다. ANONYMIZED는 anonymized_at과 함께 바뀐다(묶음 CHECK)
        for (String status : List.of("INACTIVE", "ACTIVE")) {
            jdbc.update("UPDATE customer SET status = ? WHERE id = ?", status, customerA);
            assertThat(jdbc.queryForObject("SELECT status FROM customer WHERE id = ?", String.class, customerA))
                .isEqualTo(status);
        }
        jdbc.update("UPDATE customer SET status = 'ANONYMIZED', anonymized_at = ? WHERE id = ?", NOW, customerA);
        assertThat(jdbc.queryForObject("SELECT status FROM customer WHERE id = ?", String.class, customerA))
            .isEqualTo("ANONYMIZED");
        assertThat(jdbc.queryForObject("SELECT anonymized_at IS NOT NULL FROM customer WHERE id = ?",
            Boolean.class, customerA)).isTrue();

        assertRejectedBy(CHECK_VIOLATION, "ck_customer_status",
            "UPDATE customer SET status = ? WHERE id = ?", "DELETED", customerA);
        assertRejectedBy(CHECK_VIOLATION, "ck_customer_status",
            "INSERT INTO customer (shop_id, name, phone, status, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?)",
            shopA, "검증 고객", "010-0000-0002", "BAD", NOW, NOW);
        assertRejected(COLUMN_CANNOT_BE_NULL, "UPDATE customer SET status = NULL WHERE id = ?", customerA);
    }

    @Test
    @DisplayName("V4 ck_customer_status_anonymized_at: ANONYMIZED이면 anonymized_at 필수, 아니면 NULL이어야 함 → 3819")
    void v4_anonymizedStatusAndTimestampMoveTogether() {
        String customerSql =
            "INSERT INTO customer (shop_id, name, phone, status, anonymized_at, created_at, updated_at)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?)";
        // 양성 대조: 짝이 맞는 3가지는 저장된다
        insert(customerSql, shopA, "검증 고객", "010-0000-0003", "ACTIVE", null, NOW, NOW);
        insert(customerSql, shopA, "검증 고객", "010-0000-0004", "INACTIVE", null, NOW, NOW);
        insert(customerSql, shopA, "(삭제된 고객)", "", "ANONYMIZED", NOW, NOW, NOW);

        // 짝이 어긋나면 막힌다 (한쪽만 바꾸는 UPDATE 포함)
        assertRejectedBy(CHECK_VIOLATION, "ck_customer_status_anonymized_at", customerSql,
            shopA, "검증 고객", "010-0000-0005", "ANONYMIZED", null, NOW, NOW);
        assertRejectedBy(CHECK_VIOLATION, "ck_customer_status_anonymized_at", customerSql,
            shopA, "검증 고객", "010-0000-0006", "ACTIVE", NOW, NOW, NOW);
        assertRejectedBy(CHECK_VIOLATION, "ck_customer_status_anonymized_at", customerSql,
            shopA, "검증 고객", "010-0000-0007", "INACTIVE", NOW, NOW, NOW);
        assertRejectedBy(CHECK_VIOLATION, "ck_customer_status_anonymized_at",
            "UPDATE customer SET status = 'ANONYMIZED' WHERE id = ?", customerA);
        assertRejectedBy(CHECK_VIOLATION, "ck_customer_status_anonymized_at",
            "UPDATE customer SET anonymized_at = ? WHERE id = ?", NOW, customerA);
    }

    @Test
    @DisplayName("V4 vehicle.active: 값 없이 INSERT하면 TRUE, 기존 행도 TRUE, 비활성 저장 가능, NULL → 1048")
    void v4_vehicleActiveDefaultsToTrue() {
        assertThat(jdbc.queryForObject("SELECT active FROM vehicle WHERE id = ?", Boolean.class, vehicleA)).isTrue();
        assertThat(jdbc.queryForMap(
            "SELECT is_nullable, data_type FROM information_schema.columns"
                + " WHERE table_schema = DATABASE() AND table_name = 'vehicle' AND column_name = 'active'"))
            .containsEntry("is_nullable", "NO")
            .containsEntry("data_type", "tinyint");

        // 양성 대조: 비활성으로 저장할 수 있다
        jdbc.update("UPDATE vehicle SET active = FALSE WHERE id = ?", vehicleA);
        assertThat(jdbc.queryForObject("SELECT active FROM vehicle WHERE id = ?", Boolean.class, vehicleA)).isFalse();

        assertRejected(COLUMN_CANNOT_BE_NULL, "UPDATE vehicle SET active = NULL WHERE id = ?", vehicleB);
    }

    @Test
    @DisplayName("V5 reservation.canceled_at: NULL 허용 DATETIME·기본값 없음, 기존 예약은 NULL, CANCELED에만 값 허용, 그 밖의 상태에 값 → 3819")
    void v5_canceledAtOnlyOnCanceledReservations() {
        assertThat(jdbc.queryForMap(
            "SELECT is_nullable, data_type, column_default FROM information_schema.columns"
                + " WHERE table_schema = DATABASE() AND table_name = 'reservation' AND column_name = 'canceled_at'"))
            .containsEntry("is_nullable", "YES")
            .containsEntry("data_type", "datetime")
            .containsEntry("column_default", null);
        // 값을 쓰지 않는 기존 INSERT(setUp의 예약)는 그대로 성공하고 NULL이다
        assertThat(jdbc.queryForObject("SELECT canceled_at FROM reservation WHERE id = ?", Object.class, reservationA))
            .isNull();

        String canceledSql = "INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, assignee_staff_id,"
            + " created_by_staff_id, created_at, updated_at, canceled_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)";
        // 양성 대조: 취소된 예약은 시각이 있어도(기록 후), 없어도(기록 전 취소) 저장된다
        insert(canceledSql, shopA, vehicleA, "2026-11-25 10:00:00", "CANCELED", staffA, staffA, NOW, NOW,
            "2026-11-24 10:00:00");
        insert(canceledSql, shopA, vehicleA, "2026-11-25 10:30:00", "CANCELED", staffA, staffA, NOW, NOW, null);

        // 취소가 아닌 예약에 값이 있으면 막는다 (INSERT)
        for (String status : List.of("RESERVED", "IN_PROGRESS", "COMPLETED", "NO_SHOW")) {
            assertRejectedBy(CHECK_VIOLATION, "ck_reservation_canceled_at_status", canceledSql,
                shopA, vehicleA, "2026-11-25 11:00:00", status, staffA, staffA, NOW, NOW, "2026-11-24 10:00:00");
        }

        // UPDATE도 같다: 취소가 아닌 예약에 값을 넣을 수 없고, 값이 있는 취소를 다른 상태로 바꾸면서 값을 비우지 않으면 막는다
        assertRejectedBy(CHECK_VIOLATION, "ck_reservation_canceled_at_status",
            "UPDATE reservation SET canceled_at = ? WHERE id = ?", "2026-11-24 10:00:00", reservationA);
        long canceled = insert(canceledSql, shopA, vehicleA, "2026-11-25 12:00:00", "CANCELED", staffA, staffA, NOW, NOW,
            "2026-11-24 10:00:00");
        assertRejectedBy(CHECK_VIOLATION, "ck_reservation_canceled_at_status",
            "UPDATE reservation SET status = 'COMPLETED' WHERE id = ?", canceled);
        // 비우면서 바꾸는 것은 성공한다 (API 40 정정 흐름)
        jdbc.update("UPDATE reservation SET status = 'COMPLETED', canceled_at = NULL WHERE id = ?", canceled);
        assertThat(jdbc.queryForObject("SELECT status FROM reservation WHERE id = ?", String.class, canceled))
            .isEqualTo("COMPLETED");
    }

    private static final String CONSENT_HISTORY_SQL =
        "INSERT INTO customer_consent_history (shop_id, customer_id, consent, changed_at, changed_by_staff_id, source)"
            + " VALUES (?, ?, ?, ?, ?, ?)";

    @Test
    @DisplayName("V7 customer_consent_history: 같은 고객 여러 행 허용, source 3개 값만(3819), 다른 정비소 고객·직원 → 1452, 필수 칼럼 → 1048")
    void v7_consentHistoryRules() {
        // 양성 대조: 한 고객의 이력은 여러 행(켜고 끄기를 반복)이고 3개 출처 모두 저장된다
        insert(CONSENT_HISTORY_SQL, shopA, customerA, true, NOW, staffA, "REGISTER");
        insert(CONSENT_HISTORY_SQL, shopA, customerA, false, NOW, staffA, "UPDATE");
        insert(CONSENT_HISTORY_SQL, shopA, customerA, false, NOW, staffA, "ANONYMIZE");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM customer_consent_history WHERE customer_id = ?",
            Integer.class, customerA)).isEqualTo(3);

        assertRejectedBy(CHECK_VIOLATION, "ck_customer_consent_history_source", CONSENT_HISTORY_SQL,
            shopA, customerA, true, NOW, staffA, "IMPORT");
        // 고객은 복합 FK: B 정비소 고객을 A 정비소 이력에 넣을 수 없다
        assertRejectedBy(FK_VIOLATION, "fk_customer_consent_history_customer", CONSENT_HISTORY_SQL,
            shopA, customerB, true, NOW, staffA, "UPDATE");
        // 직원은 토큰 값이라 단일 FK(07 5.1): 정비소 일치는 DB가 아니라 토큰이 보장하고, 없는 직원 id만 막는다
        assertRejectedBy(FK_VIOLATION, "fk_customer_consent_history_staff", CONSENT_HISTORY_SQL,
            shopA, customerA, true, NOW, 999_999_999L, "UPDATE");
        // 필수 칼럼
        assertRejected(COLUMN_CANNOT_BE_NULL, CONSENT_HISTORY_SQL, shopA, customerA, null, NOW, staffA, "UPDATE");
        assertRejected(COLUMN_CANNOT_BE_NULL, CONSENT_HISTORY_SQL, shopA, customerA, true, null, staffA, "UPDATE");
        assertRejected(NO_DEFAULT_VALUE,
            "INSERT INTO customer_consent_history (shop_id, customer_id, consent, changed_by_staff_id, source)"
                + " VALUES (?, ?, ?, ?, ?)",
            shopA, customerA, true, staffA, "UPDATE");
    }

    private static final String MESSAGE_TEMPLATE_SQL =
        "INSERT INTO message_template (shop_id, type, body, updated_by_staff_id, created_at, updated_at)"
            + " VALUES (?, ?, ?, ?, ?, ?)";

    @Test
    @DisplayName("V6 message_template: version 기본 0, 정비소·유형당 1행(1062 uk_message_template_shop_id_type), CYCLE 밖 → 3819, 다른 정비소는 성공, 없는 계정 → 1452")
    void v6_messageTemplateRules() {
        // 양성 대조: A 정비소 1행 저장, version 기본 0
        long a = insert(MESSAGE_TEMPLATE_SQL, shopA, "CYCLE", "{차량목록}", staffA, NOW, NOW);
        assertThat(jdbc.queryForObject("SELECT version FROM message_template WHERE id = ?", Integer.class, a)).isZero();

        // B 정비소에는 아직 행이 없으므로 아래 거부는 UNIQUE가 아니라 해당 제약 때문이다
        // 수정한 계정은 존재해야 한다
        assertRejectedBy(FK_VIOLATION, "fk_message_template_staff", MESSAGE_TEMPLATE_SQL,
            shopB, "CYCLE", "본문", 999_999_999L, NOW, NOW);
        // 필수 칼럼: 본문 NULL → 1048, 시각 칼럼 생략(DEFAULT 없음) → 1364
        assertRejected(COLUMN_CANNOT_BE_NULL, MESSAGE_TEMPLATE_SQL, shopB, "CYCLE", null, staffB, NOW, NOW);
        assertRejected(NO_DEFAULT_VALUE,
            "INSERT INTO message_template (shop_id, type, body, updated_by_staff_id) VALUES (?, ?, ?, ?)",
            shopB, "CYCLE", "본문", staffB);

        // 같은 유형이어도 정비소가 다르면 각자 1행
        insert(MESSAGE_TEMPLATE_SQL, shopB, "CYCLE", "{차량목록}", staffB, NOW, NOW);
        // 같은 정비소·같은 유형 두 번째 행은 UNIQUE가 막는다 (서비스가 이 이름으로 첫 저장 경합을 409로 바꾼다)
        assertRejectedBy(DUPLICATE_KEY, "uk_message_template_shop_id_type", MESSAGE_TEMPLATE_SQL,
            shopA, "CYCLE", "다른 본문", staffA, NOW, NOW);
        // 유형 값은 지금 CYCLE 하나
        assertRejectedBy(CHECK_VIOLATION, "ck_message_template_type", MESSAGE_TEMPLATE_SQL,
            shopA, "OTHER", "본문", staffA, NOW, NOW);
    }

    private static final String PART_SQL =
        "INSERT INTO part (shop_id, part_no, name, category, unit, current_quantity, safety_quantity, created_at, updated_at)"
            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)";
    private static final String STOCK_MOVEMENT_SQL =
        "INSERT INTO stock_movement (shop_id, part_id, type, delta, before_quantity, after_quantity, staff_id, created_at)"
            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?)";
    private static final String USAGE_SQL =
        "INSERT INTO maintenance_part_usage (shop_id, vehicle_id, visit_key, part_id, quantity, source, created_at, updated_at)"
            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?)";

    @Test
    @DisplayName("V8 재고: 다른 정비소 부품·차량을 가리키는 이동·사용 → 1452, 현재고 음수·후 ≠ 전 + 증감·목록 밖 값 → 3819, 품번 대소문자 무시 중복 → 1062")
    void v8_inventoryRules() {
        // 양성 대조: A 정비소 부품, version 기본 0, 같은 정비소 이동·사용은 저장된다
        long partA = insert(PART_SQL, shopA, "EO-1", "엔진오일", "OIL", "L", 5, 1, NOW, NOW);
        long partB = insert(PART_SQL, shopB, "EO-1", "엔진오일", "OIL", "L", 5, 1, NOW, NOW);
        assertThat(jdbc.queryForObject("SELECT version FROM part WHERE id = ?", Integer.class, partA)).isZero();
        insert(STOCK_MOVEMENT_SQL, shopA, partA, "DISPOSE", -1, 5, 4, staffA, NOW);
        insert(USAGE_SQL, shopA, vehicleA, VISIT_KEY, partA, 1, "STOCK", NOW, NOW);

        // 정비소 격리 (I-3): 다른 정비소 부품·차량
        assertRejectedBy(FK_VIOLATION, "fk_stock_movement_part", STOCK_MOVEMENT_SQL,
            shopA, partB, "DISPOSE", -1, 5, 4, staffA, NOW);
        assertRejectedBy(FK_VIOLATION, "fk_maintenance_part_usage_part", USAGE_SQL,
            shopA, vehicleA, VISIT_KEY, partB, 1, "STOCK", NOW, NOW);
        // 위 양성 대조와 다른 방문 키 — 같은 키면 UNIQUE(1062)가 먼저 걸린다
        assertRejectedBy(FK_VIOLATION, "fk_maintenance_part_usage_vehicle", USAGE_SQL,
            shopA, vehicleB, "00000000-0000-0000-0000-000000000008", partA, 1, "STOCK", NOW, NOW);

        // 수량 규칙: 현재고 음수, 후 = 전 + 증감, 이동 후 음수
        assertRejectedBy(CHECK_VIOLATION, "ck_part_current_quantity", PART_SQL,
            shopA, "NEG-1", "음수", "ETC", "EA", -1, 0, NOW, NOW);
        assertRejectedBy(CHECK_VIOLATION, "ck_stock_movement_after", STOCK_MOVEMENT_SQL,
            shopA, partA, "DISPOSE", -1, 5, 3, staffA, NOW);
        assertRejectedBy(CHECK_VIOLATION, "ck_stock_movement_quantity", STOCK_MOVEMENT_SQL,
            shopA, partA, "DISPOSE", -5, 4, -1, staffA, NOW);
        // 목록 밖 값
        assertRejectedBy(CHECK_VIOLATION, "ck_part_category", PART_SQL,
            shopA, "CAT-1", "분류", "WHEEL", "EA", 0, 0, NOW, NOW);
        assertRejectedBy(CHECK_VIOLATION, "ck_part_unit", PART_SQL, shopA, "UNIT-1", "단위", "ETC", "BOX", 0, 0, NOW, NOW);
        assertRejectedBy(CHECK_VIOLATION, "ck_stock_movement_type", STOCK_MOVEMENT_SQL,
            shopA, partA, "STEAL", -1, 4, 3, staffA, NOW);
        assertRejectedBy(CHECK_VIOLATION, "ck_maintenance_part_usage_source", USAGE_SQL,
            shopA, vehicleA, "00000000-0000-0000-0000-000000000009", partA, 1, "GIFT", NOW, NOW);
        // 품번은 정비소 안에서 대소문자 무시로 하나(빈칸 확정 16), 같은 방문·같은 부품은 한 줄
        assertRejectedBy(DUPLICATE_KEY, "uk_part_shop_id_part_no", PART_SQL,
            shopA, "eo-1", "소문자 품번", "OIL", "L", 0, 0, NOW, NOW);
        assertRejectedBy(DUPLICATE_KEY, "uk_maintenance_part_usage_shop_id_visit_key_part_id", USAGE_SQL,
            shopA, vehicleA, VISIT_KEY, partA, 2, "EXTERNAL", NOW, NOW);
    }

    @Test
    @DisplayName("V3 terms_agreement: 같은 정비소·같은 버전 두 번 → 1062, 다른 버전·다른 정비소는 성공, 없는 계정 → 1452")
    void v3_termsAgreementRules() {
        // 양성 대조
        insert(TERMS_SQL, shopA, staffA, "2026-12-01", NOW);
        insert(TERMS_SQL, shopA, staffA, "2027-01-01", NOW);
        insert(TERMS_SQL, shopB, staffB, "2026-12-01", NOW);

        assertRejectedBy(DUPLICATE_KEY, "uk_terms_agreement_shop_id_terms_version", TERMS_SQL,
            shopA, staffA, "2026-12-01", NOW);
        assertRejectedBy(FK_VIOLATION, "fk_terms_agreement_staff", TERMS_SQL,
            shopA, 999_999_999L, "2027-02-01", NOW);
        assertRejected(COLUMN_CANNOT_BE_NULL, TERMS_SQL, shopA, staffA, null, NOW);
        assertRejected(COLUMN_CANNOT_BE_NULL, TERMS_SQL, shopA, staffA, "2027-03-01", null);
    }

    // ---------- helpers ----------

    private long insertStaff(long shopId, String loginId, String role) {
        return insert("INSERT INTO staff (shop_id, login_id, password_hash, name, role, created_at)"
            + " VALUES (?, ?, ?, ?, ?, ?)", shopId, loginId, "{noop}x", "검증 " + role, role, NOW);
    }

    private List<String> columnsOf(String table) {
        return jdbc.queryForList(
            "SELECT column_name AS c FROM information_schema.columns"
                + " WHERE table_schema = DATABASE() AND table_name = ? ORDER BY ordinal_position",
            String.class, table);
    }

    private String checkClause(String constraintName) {
        return jdbc.queryForObject(
            "SELECT check_clause FROM information_schema.check_constraints"
                + " WHERE constraint_schema = DATABASE() AND constraint_name = ?",
            String.class, constraintName);
    }

    /** 인덱스 칼럼을 순서대로 쉼표로 이어 돌려준다. 인덱스가 없으면 null. */
    private String indexColumns(String table, String indexName) {
        return jdbc.queryForObject(
            "SELECT GROUP_CONCAT(column_name ORDER BY seq_in_index) FROM information_schema.statistics"
                + " WHERE table_schema = DATABASE() AND table_name = ? AND index_name = ?",
            String.class, table, indexName);
    }

    private long insertCustomer(long shopId) {
        return insert("INSERT INTO customer (shop_id, name, phone, created_at, updated_at) VALUES (?, ?, ?, ?, ?)",
            shopId, "검증 고객", "010-0000-0001", NOW, NOW);
    }

    private long insert(String sql, Object... args) {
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

    private void assertRejected(int expectedErrorCode, String sql, Object... args) {
        Throwable thrown = catchThrowable(() -> jdbc.update(sql, args));
        assertThat(thrown).as("should be rejected: %s", sql).isNotNull();
        assertThat(mysqlErrorCode(thrown)).as("MySQL error code for: %s (%s)", sql, thrown.getMessage())
            .isEqualTo(expectedErrorCode);
    }

    /** 오류 번호와 함께, 어느 제약이 막았는지(MySQL 메시지의 제약 이름)까지 확인한다. */
    private void assertRejectedBy(int expectedErrorCode, String constraintName, String sql, Object... args) {
        Throwable thrown = catchThrowable(() -> jdbc.update(sql, args));
        assertThat(thrown).as("should be rejected by %s: %s", constraintName, sql).isNotNull();
        assertThat(mysqlErrorCode(thrown)).as("MySQL error code for: %s (%s)", sql, thrown.getMessage())
            .isEqualTo(expectedErrorCode);
        // FK(1452)는 `이름`, CHECK(3819)는 '이름', UNIQUE(1062)는 '테이블.이름' 으로 메시지에 나온다
        assertThat(mysqlMessage(thrown)).as("violated constraint for: %s", sql)
            .containsAnyOf("`" + constraintName + "`", "'" + constraintName + "'", "." + constraintName + "'");
    }

    private static String mysqlMessage(Throwable t) {
        for (Throwable cur = t; cur != null; cur = cur.getCause()) {
            if (cur instanceof SQLException e && e.getErrorCode() != 0) {
                return e.getMessage();
            }
        }
        return "";
    }

    private static int mysqlErrorCode(Throwable t) {
        for (Throwable cur = t; cur != null; cur = cur.getCause()) {
            if (cur instanceof SQLException e && e.getErrorCode() != 0) {
                return e.getErrorCode();
            }
        }
        return -1;
    }
}
