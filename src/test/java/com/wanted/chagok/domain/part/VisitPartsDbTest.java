package com.wanted.chagok.domain.part;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.wanted.chagok.domain.maintenance.dto.UsageInput;
import com.wanted.chagok.domain.maintenance.dto.VisitPartsRequest;
import com.wanted.chagok.domain.maintenance.dto.VisitPartsResponse;
import com.wanted.chagok.domain.maintenance.dto.VisitSaveRequest;
import com.wanted.chagok.domain.maintenance.dto.VisitSaveRequest.RecordInput;
import com.wanted.chagok.domain.maintenance.dto.VisitSaveResponse;
import com.wanted.chagok.domain.maintenance.entity.RecordType;
import com.wanted.chagok.domain.maintenance.service.MaintenanceService;
import com.wanted.chagok.domain.part.dto.MovementCreateRequest;
import com.wanted.chagok.domain.part.dto.PartCreateRequest;
import com.wanted.chagok.domain.part.entity.Part;
import com.wanted.chagok.domain.part.entity.Part.PartInfo;
import com.wanted.chagok.domain.part.entity.PartCategory;
import com.wanted.chagok.domain.part.repository.PartRepository;
import com.wanted.chagok.domain.part.service.PartService;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.auth.StaffRole;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * P2-E4 2차: 방문에 쓴 부품(API 12 {@code parts}·83·84)이 실제 DB에서 재고·이동 이력·정비 기록과 함께 움직이는지 본다
 * (chagok-docs#335 계약 3·4장 — 같은 트랜잭션·부분 저장 없음, STOCK 차이만 이동, 멱등, version 유지, 정비소 격리, 동시 출고에도 음수 없음).
 *
 * <p>동시 시험은 스레드마다 별도 트랜잭션이어야 하므로 클래스에 {@code @Transactional}을 붙이지 않고, 넣은 행은 {@code @AfterEach}에서 직접
 * 지운다. 빈 MySQL이 필요하다({@code ./gradlew dbTest}, CI db-test). 두 스레드가 같은 순간 시작하도록 맞추지만 실행 순서는 보장되지 않는다 —
 * 어떤 순서로 실행돼도 결과가 같게 단정했고, 겹칠 때 행 잠금·부품 오름차순 잠금이 막는 것을 증명한다.
 */
@Tag("db")
@SpringBootTest
class VisitPartsDbTest {

    @Autowired
    private MaintenanceService maintenance;

    @Autowired
    private PartService partService;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Clock clock;

    @Autowired
    private PartRepository partRepository;

    @Autowired
    private PlatformTransactionManager txManager;

    @Autowired
    private TransactionTemplate tx;

    private long shopA;
    private long ownerA;
    private long mechanicA;
    private long otherMechanicA;
    private long vehicleA;
    private long itemA;
    private long shopB;
    private long ownerB;

    @BeforeEach
    void data() {
        shopA = insertShop("부품사용시험A", "02-900-0091");
        ownerA = insertStaff(shopA, "OWNER", "vp_owner_a_" + shopA, "사장A");
        mechanicA = insertStaff(shopA, "MECHANIC", "vp_mech_a_" + shopA, "정비사A");
        otherMechanicA = insertStaff(shopA, "MECHANIC", "vp_mech_a2_" + shopA, "정비사A2");
        jdbc.update("INSERT INTO customer (shop_id, name, phone, consent, created_at, updated_at) VALUES (?, '시험고객', '010-9000-0091', FALSE, NOW(), NOW())", shopA);
        long customer = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        jdbc.update("INSERT INTO vehicle (shop_id, customer_id, plate_number, model, model_year, latest_mileage, created_at, updated_at) VALUES (?, ?, '91가0091', '아반떼', 2018, 50000, NOW(), NOW())",
            shopA, customer);
        vehicleA = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        jdbc.update("INSERT INTO service_item (shop_id, code, name, cycle_months, cycle_km, active, sort_order, created_at) VALUES (?, 'ENGINE_OIL', '엔진오일', 6, 10000, TRUE, 1, NOW())", shopA);
        itemA = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);

        shopB = insertShop("부품사용시험B", "02-900-0092");
        ownerB = insertStaff(shopB, "OWNER", "vp_owner_b_" + shopB, "사장B");
    }

    @AfterEach
    void cleanUp() {
        for (long shop : new long[] {shopA, shopB}) {
            jdbc.update("DELETE FROM stock_movement WHERE shop_id = ?", shop);
            jdbc.update("DELETE FROM maintenance_part_usage WHERE shop_id = ?", shop);
            jdbc.update("DELETE FROM maintenance_record_revision WHERE shop_id = ?", shop);
            jdbc.update("DELETE FROM maintenance_record WHERE shop_id = ?", shop);
            jdbc.update("DELETE FROM part WHERE shop_id = ?", shop);
            jdbc.update("DELETE FROM service_item WHERE shop_id = ?", shop);
            jdbc.update("DELETE FROM vehicle WHERE shop_id = ?", shop);
            jdbc.update("DELETE FROM customer WHERE shop_id = ?", shop);
            jdbc.update("DELETE FROM staff WHERE shop_id = ?", shop);
            jdbc.update("DELETE FROM shop WHERE id = ?", shop);
        }
    }

    private long insertShop(String name, String phone) {
        jdbc.update("INSERT INTO shop (name, phone, status, created_at) VALUES (?, ?, 'ACTIVE', NOW())", name, phone);
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private long insertStaff(long shop, String role, String loginId, String name) {
        jdbc.update("INSERT INTO staff (shop_id, login_id, password_hash, name, role, password_change_required, created_at) "
            + "VALUES (?, ?, 'x', ?, ?, FALSE, NOW())", shop, loginId, name, role);
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private long createPart(long shop, long staff, String partNo, String unit, String quantity) {
        return partService.create(shop, staff, new PartCreateRequest(partNo, "부품 " + partNo, "ETC", null, null, unit,
            new BigDecimal(quantity), BigDecimal.ZERO, null, null)).partId();
    }

    /** 다른 고객의 다른 차량 — 차량·고객 잠금이 겹치지 않아 부품 행 잠금만 두 요청을 직렬화한다. */
    private long newVehicle(String plate) {
        jdbc.update("INSERT INTO customer (shop_id, name, phone, consent, created_at, updated_at) VALUES (?, '시험고객2', ?, FALSE, NOW(), NOW())",
            shopA, "010-9100-" + plate.substring(plate.length() - 4));
        long customer = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        jdbc.update("INSERT INTO vehicle (shop_id, customer_id, plate_number, model, model_year, latest_mileage, created_at, updated_at) VALUES (?, ?, ?, '아반떼', 2018, 50000, NOW(), NOW())",
            shopA, customer, plate);
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private VisitSaveResponse saveVisit(long staff, List<UsageInput> parts) {
        return saveVisit(vehicleA, staff, parts);
    }

    private VisitSaveResponse saveVisit(long vehicle, long staff, List<UsageInput> parts) {
        return maintenance.saveVisit(shopA, staff, vehicle, new VisitSaveRequest(LocalDate.now(clock).minusDays(1), 50_000, null,
            null, List.of(new RecordInput(itemA, RecordType.REPLACE, null, null, null, null)), parts));
    }

    private static UsageInput stock(long partId, String quantity) {
        return new UsageInput(partId, new BigDecimal(quantity), "STOCK");
    }

    private LoginStaff owner() {
        return new LoginStaff(ownerA, shopA, StaffRole.OWNER);
    }

    private BigDecimal quantity(long partId) {
        return jdbc.queryForObject("SELECT current_quantity FROM part WHERE id = ?", BigDecimal.class, partId);
    }

    private int version(long partId) {
        return jdbc.queryForObject("SELECT version FROM part WHERE id = ?", Integer.class, partId);
    }

    private int movements(long partId, String type) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM stock_movement WHERE part_id = ? AND type = ?", Integer.class, partId, type);
    }

    private static BusinessException businessError(Throwable t) {
        assertThat(t).isInstanceOf(BusinessException.class);
        return (BusinessException) t;
    }

    @Test
    @DisplayName("12 parts: 기록과 같은 트랜잭션에서 STOCK분만 줄고(EXTERNAL은 그대로), 이동에 차량·방문·기록한 계정이 남으며, 부품 version은 오르지 않는다")
    void save_deductsStockKeepsVersion() {
        long oil = createPart(shopA, ownerA, "OIL-1", "L", "10");
        long bolt = createPart(shopA, ownerA, "BOLT-1", "EA", "4");

        VisitSaveResponse res = saveVisit(mechanicA, List.of(stock(oil, "3.5"),
            new UsageInput(bolt, new BigDecimal("2"), "EXTERNAL")));

        assertThat(quantity(oil)).isEqualByComparingTo("6.5");
        assertThat(quantity(bolt)).isEqualByComparingTo("4");
        assertThat(version(oil)).isZero(); // 확정값 4: 정비 차감은 version을 올리지 않는다
        assertThat(jdbc.queryForObject("SELECT last_used_at IS NOT NULL FROM part WHERE id = ?", Boolean.class, oil)).isTrue();
        Map<String, Object> move = jdbc.queryForMap(
            "SELECT type, delta, before_quantity, after_quantity, staff_id, vehicle_id, visit_key FROM stock_movement WHERE part_id = ? AND type = 'MAINTENANCE_OUT'",
            oil);
        assertThat((BigDecimal) move.get("delta")).isEqualByComparingTo("-3.5");
        assertThat((BigDecimal) move.get("before_quantity")).isEqualByComparingTo("10");
        assertThat((BigDecimal) move.get("after_quantity")).isEqualByComparingTo("6.5");
        assertThat(((Number) move.get("staff_id")).longValue()).isEqualTo(mechanicA);
        assertThat(((Number) move.get("vehicle_id")).longValue()).isEqualTo(vehicleA);
        assertThat(move.get("visit_key")).isEqualTo(res.visitKey());
        assertThat(movements(bolt, "MAINTENANCE_OUT")).isZero();

        VisitPartsResponse usage = maintenance.getVisitParts(shopA, vehicleA, res.visitKey());
        assertThat(usage.parts()).extracting(VisitPartsResponse.Usage::partId).containsExactly(oil, bolt);
        assertThat(usage.parts().get(0).quantity().toPlainString()).isEqualTo("3.5");
        assertThat(usage.parts().get(1).source()).isEqualTo("EXTERNAL");
    }

    @Test
    @DisplayName("12 parts: 재고가 모자라면 409 INSUFFICIENT_STOCK이고 정비 기록·사용 줄·이동·현재고가 하나도 남지 않는다(부분 저장 없음)")
    void save_insufficientStock_rollsBackEverything() {
        long enough = createPart(shopA, ownerA, "ENOUGH", "EA", "10");
        long scarce = createPart(shopA, ownerA, "SCARCE", "EA", "2");

        assertThatThrownBy(() -> saveVisit(ownerA, List.of(stock(enough, "1"), stock(scarce, "3"))))
            .satisfies(t -> {
                BusinessException e = businessError(t);
                assertThat(e.code()).isEqualTo(ErrorCode.INSUFFICIENT_STOCK);
                assertThat(((Map<?, ?>) e.details()).get("partId")).isEqualTo(scarce);
            });

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM maintenance_record WHERE shop_id = ?", Long.class, shopA)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM maintenance_part_usage WHERE shop_id = ?", Long.class, shopA)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stock_movement WHERE shop_id = ? AND type <> 'INITIAL'", Long.class, shopA)).isZero();
        assertThat(quantity(enough)).isEqualByComparingTo("10"); // 앞에서 잠그고 줄인 부품도 되돌아온다
        assertThat(quantity(scarce)).isEqualByComparingTo("2");
    }

    @Test
    @DisplayName("12 parts: 다른 정비소의 partId면 404이고 정비 기록도 저장되지 않는다(X)")
    void save_otherShopPart_is404_andSavesNothing() {
        long foreign = createPart(shopB, ownerB, "B-1", "EA", "10");

        assertThatThrownBy(() -> saveVisit(ownerA, List.of(stock(foreign, "1"))))
            .satisfies(t -> assertThat(businessError(t).code()).isEqualTo(ErrorCode.NOT_FOUND));

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM maintenance_record WHERE shop_id = ?", Long.class, shopA)).isZero();
        assertThat(quantity(foreign)).isEqualByComparingTo("10");
    }

    @Test
    @DisplayName("84: 늘리면 CORRECTION(−), 줄이면 CORRECTION(+), 같은 목록을 다시 보내면 이동·현재고 변화 없음(멱등), 빈 목록은 모두 되돌림 — version은 계속 0")
    void replace_correctsAndIsIdempotent() {
        long part = createPart(shopA, ownerA, "COR-1", "EA", "10");
        String visit = saveVisit(ownerA, List.of(stock(part, "3"))).visitKey();
        assertThat(quantity(part)).isEqualByComparingTo("7");

        maintenance.replaceVisitParts(owner(), vehicleA, visit, new VisitPartsRequest(List.of(stock(part, "5"))));
        assertThat(quantity(part)).isEqualByComparingTo("5");
        assertThat(movements(part, "MAINTENANCE_CORRECTION")).isEqualTo(1);

        maintenance.replaceVisitParts(owner(), vehicleA, visit, new VisitPartsRequest(List.of(stock(part, "5"))));
        assertThat(quantity(part)).isEqualByComparingTo("5");
        assertThat(movements(part, "MAINTENANCE_CORRECTION")).isEqualTo(1); // 두 번째는 차이 0

        maintenance.replaceVisitParts(owner(), vehicleA, visit, new VisitPartsRequest(List.of(stock(part, "2"))));
        assertThat(quantity(part)).isEqualByComparingTo("8");
        assertThat(jdbc.queryForObject("SELECT delta FROM stock_movement WHERE part_id = ? AND type = 'MAINTENANCE_CORRECTION' ORDER BY id DESC LIMIT 1",
            BigDecimal.class, part)).isEqualByComparingTo("3");

        VisitPartsResponse cleared = maintenance.replaceVisitParts(owner(), vehicleA, visit, new VisitPartsRequest(List.of()));
        assertThat(cleared.parts()).isEmpty();
        assertThat(quantity(part)).isEqualByComparingTo("10");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM maintenance_part_usage WHERE shop_id = ?", Long.class, shopA)).isZero();
        assertThat(version(part)).isZero();
        // 이동 이력의 후 = 전 + 증감이 줄마다 이어진다
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stock_movement WHERE part_id = ? AND after_quantity <> before_quantity + delta",
            Long.class, part)).isZero();
    }

    @Test
    @DisplayName("84: 재고 부족 409면 사용 목록·현재고가 그대로다 / EXTERNAL로 바꾸면 재고로 돌아온다")
    void replace_insufficientKeepsState_andExternalReturnsStock() {
        long part = createPart(shopA, ownerA, "INS-1", "EA", "5");
        String visit = saveVisit(ownerA, List.of(stock(part, "4"))).visitKey(); // 현재고 1

        assertThatThrownBy(() -> maintenance.replaceVisitParts(owner(), vehicleA, visit, new VisitPartsRequest(List.of(stock(part, "6")))))
            .satisfies(t -> assertThat(businessError(t).code()).isEqualTo(ErrorCode.INSUFFICIENT_STOCK));
        assertThat(quantity(part)).isEqualByComparingTo("1");
        assertThat(maintenance.getVisitParts(shopA, vehicleA, visit).parts().get(0).quantity().toPlainString()).isEqualTo("4");

        maintenance.replaceVisitParts(owner(), vehicleA, visit,
            new VisitPartsRequest(List.of(new UsageInput(part, new BigDecimal("4"), "EXTERNAL"))));
        assertThat(quantity(part)).isEqualByComparingTo("5");
    }

    @Test
    @DisplayName("83·84 격리: 다른 정비소 토큰으로 그 방문을 부르면 404, 다른 정비소 partId를 넣어도 404 — 재고·사용 줄은 그대로")
    void otherShop_is404() {
        long part = createPart(shopA, ownerA, "ISO-1", "EA", "10");
        long foreign = createPart(shopB, ownerB, "ISO-B", "EA", "10");
        String visit = saveVisit(ownerA, List.of(stock(part, "2"))).visitKey();
        LoginStaff ownerOfB = new LoginStaff(ownerB, shopB, StaffRole.OWNER);

        assertThatThrownBy(() -> maintenance.getVisitParts(shopB, vehicleA, visit))
            .satisfies(t -> assertThat(businessError(t).code()).isEqualTo(ErrorCode.NOT_FOUND));
        assertThatThrownBy(() -> maintenance.replaceVisitParts(ownerOfB, vehicleA, visit, new VisitPartsRequest(List.of())))
            .satisfies(t -> assertThat(businessError(t).code()).isEqualTo(ErrorCode.NOT_FOUND));
        assertThatThrownBy(() -> maintenance.replaceVisitParts(owner(), vehicleA, visit,
            new VisitPartsRequest(List.of(stock(part, "2"), stock(foreign, "1")))))
            .satisfies(t -> assertThat(businessError(t).code()).isEqualTo(ErrorCode.NOT_FOUND));

        assertThat(quantity(part)).isEqualByComparingTo("8");
        assertThat(quantity(foreign)).isEqualByComparingTo("10");
        assertThat(maintenance.getVisitParts(shopA, vehicleA, visit).parts()).hasSize(1);
    }

    @Test
    @DisplayName("84 권한: 담당이 아닌 정비사는 403 FORBIDDEN, 담당 정비사와 사장은 허용 — 거절되면 재고가 그대로")
    void replace_mechanicMustBeAssignee() {
        long part = createPart(shopA, ownerA, "PERM-1", "EA", "10");
        String visit = saveVisit(mechanicA, List.of(stock(part, "2"))).visitKey(); // 담당 = mechanicA

        LoginStaff other = new LoginStaff(otherMechanicA, shopA, StaffRole.MECHANIC);
        assertThatThrownBy(() -> maintenance.replaceVisitParts(other, vehicleA, visit, new VisitPartsRequest(List.of(stock(part, "9")))))
            .satisfies(t -> assertThat(businessError(t).code()).isEqualTo(ErrorCode.FORBIDDEN));
        assertThat(quantity(part)).isEqualByComparingTo("8");

        LoginStaff assignee = new LoginStaff(mechanicA, shopA, StaffRole.MECHANIC);
        maintenance.replaceVisitParts(assignee, vehicleA, visit, new VisitPartsRequest(List.of(stock(part, "3"))));
        assertThat(quantity(part)).isEqualByComparingTo("7");
    }

    @Test
    @DisplayName("동시 출고: 현재고 5에 서로 다른 두 방문이 3개씩 쓰면 한 건만 반영(현재고 2)되고 다른 쪽은 409 INSUFFICIENT_STOCK — 음수 재고 없음")
    void concurrentOutflows_neverNegative() throws Exception {
        long part = createPart(shopA, ownerA, "CONC-1", "EA", "5");
        long vehicle2 = newVehicle("92가0092");
        String visit1 = saveVisit(ownerA, List.of()).visitKey();
        String visit2 = saveVisit(vehicle2, ownerA, List.of()).visitKey();

        List<Throwable> results = runTogether(
            () -> maintenance.replaceVisitParts(owner(), vehicleA, visit1, new VisitPartsRequest(List.of(stock(part, "3")))),
            () -> maintenance.replaceVisitParts(owner(), vehicle2, visit2, new VisitPartsRequest(List.of(stock(part, "3")))));

        assertThat(results.stream().filter(t -> t == null)).hasSize(1);
        Throwable failed = results.stream().filter(t -> t != null).findFirst().orElseThrow();
        assertThat(businessError(failed).code()).isEqualTo(ErrorCode.INSUFFICIENT_STOCK);
        assertThat(quantity(part)).isEqualByComparingTo("2");
        assertThat(movements(part, "MAINTENANCE_CORRECTION")).isEqualTo(1);
        assertThat(version(part)).isZero();
    }

    @Test
    @DisplayName("같은 방문에 같은 84를 동시에 보내도 한 번만 차감된다(방문 행 잠금으로 순서를 맞추고 두 번째는 차이 0) — 차량 행을 쥐고 둘 다 대기시킨 뒤 풀어 반드시 겹친다")
    void concurrentSameVisit_deductsOnce() throws Exception {
        long part = createPart(shopA, ownerA, "SAME-1", "EA", "10");
        String visit = saveVisit(ownerA, List.of()).visitKey();

        List<Throwable> results = runBlockedBehindRowLock("vehicle", vehicleA,
            () -> maintenance.replaceVisitParts(owner(), vehicleA, visit, new VisitPartsRequest(List.of(stock(part, "3")))),
            () -> maintenance.replaceVisitParts(owner(), vehicleA, visit, new VisitPartsRequest(List.of(stock(part, "3")))));

        assertThat(results).containsOnlyNulls();
        assertThat(quantity(part)).isEqualByComparingTo("7"); // 두 번 깎였다면 4
        assertThat(movements(part, "MAINTENANCE_CORRECTION")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM maintenance_part_usage WHERE shop_id = ?", Long.class, shopA)).isEqualTo(1L);
    }

    @Test
    @DisplayName("사장이 부품을 읽은 뒤 저장하기 전에 정비 차감이 커밋돼도, 정보 수정(78 경로)이 현재고를 옛 값으로 되돌리지 않는다(@DynamicUpdate)")
    void partInfoUpdateDoesNotOverwriteMaintenanceDeduction() {
        long part = createPart(shopA, ownerA, "LOST-1", "EA", "10");
        TransactionTemplate separate = new TransactionTemplate(txManager);
        separate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        tx.executeWithoutResult(status -> {
            // 사장의 78: 잠그지 않고 읽는다(현재고 10)
            Part loaded = partRepository.findByIdAndShopId(part, shopA).orElseThrow();
            // 그 사이 다른 트랜잭션에서 정비 사용 3개가 커밋된다(version을 올리지 않는 벌크 갱신)
            separate.executeWithoutResult(inner -> saveVisit(ownerA, List.of(stock(part, "3"))));
            loaded.changeInfo(new PartInfo("LOST-1", "이름만 바꿈", PartCategory.ETC, null, null, BigDecimal.ZERO, null, null));
            partRepository.flush();
        });

        assertThat(quantity(part)).isEqualByComparingTo("7"); // 전체 칼럼 UPDATE였다면 10으로 되돌아간다
        assertThat(jdbc.queryForObject("SELECT name FROM part WHERE id = ?", String.class, part)).isEqualTo("이름만 바꿈");
        assertThat(version(part)).isEqualTo(1); // 사람이 바꾼 정보 수정은 version을 올린다
    }

    @Test
    @DisplayName("81 입출고와 84 정비 사용이 같은 부품에 동시에 와도 한쪽만 반영되고 음수 재고가 없다 — 부품 행을 쥔 채 둘 다 대기시킨 뒤 풀어 반드시 겹친다 (chagok-backend#279)")
    void movementAndVisitPartsOnSamePart_neverNegative() throws Exception {
        long part = createPart(shopA, ownerA, "MIX-1", "EA", "5");
        String visit = saveVisit(ownerA, List.of()).visitKey();

        List<Throwable> results = runBlockedBehindRowLock("part", part,
            () -> partService.move(shopA, ownerA, part, new MovementCreateRequest("DISPOSE", new BigDecimal("3"), null, 0)),
            () -> maintenance.replaceVisitParts(owner(), vehicleA, visit, new VisitPartsRequest(List.of(stock(part, "3")))));

        // 어느 쪽이 먼저 잠가도 3개를 두 번 뺄 수는 없다: 먼저 잠근 쪽만 반영되고(현재고 2), 다른 쪽은 재고 부족이다
        assertThat(results.stream().filter(t -> t == null)).hasSize(1);
        Throwable failed = results.stream().filter(t -> t != null).findFirst().orElseThrow();
        assertThat(businessError(failed).code()).isIn(ErrorCode.INSUFFICIENT_STOCK, ErrorCode.CONCURRENT_MODIFICATION);
        assertThat(quantity(part)).isEqualByComparingTo("2");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stock_movement WHERE part_id = ? AND type IN ('DISPOSE', 'MAINTENANCE_CORRECTION')",
            Integer.class, part)).isEqualTo(1);
    }

    @Test
    @DisplayName("같은 부품 둘을 서로 반대 순서로 보내는 두 방문이 동시에 와도 교착 없이 둘 다 반영된다(부품 id 오름차순 잠금)")
    void oppositeOrderParts_noDeadlock() throws Exception {
        long first = createPart(shopA, ownerA, "ORD-1", "EA", "10");
        long second = createPart(shopA, ownerA, "ORD-2", "EA", "10");
        long vehicle2 = newVehicle("93가0093");
        String visit1 = saveVisit(ownerA, List.of()).visitKey();
        String visit2 = saveVisit(vehicle2, ownerA, List.of()).visitKey();

        List<Throwable> results = runTogether(
            () -> maintenance.replaceVisitParts(owner(), vehicleA, visit1,
                new VisitPartsRequest(List.of(stock(first, "1"), stock(second, "1")))),
            () -> maintenance.replaceVisitParts(owner(), vehicle2, visit2,
                new VisitPartsRequest(List.of(stock(second, "2"), stock(first, "2")))));

        assertThat(results).containsOnlyNulls();
        assertThat(quantity(first)).isEqualByComparingTo("7");
        assertThat(quantity(second)).isEqualByComparingTo("7");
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

    /**
     * 시험 스레드가 그 행(차량·부품)을 {@code FOR UPDATE}로 쥔 채 두 호출을 시작해 둘 다 행 잠금 앞에서 기다리게 하고, 잠시 뒤 놓는다.
     * 두 요청이 같은 순간 겹치는 것이 보장되므로, 방문 행 잠금·잠금 이후 읽기를 빼면 중복 차감이 드러난다.
     */
    private List<Throwable> runBlockedBehindRowLock(String table, long id, Runnable first, Runnable second) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Throwable>> futures = new ArrayList<>();
            tx.executeWithoutResult(status -> {
                jdbc.queryForObject("SELECT id FROM " + table + " WHERE id = ? FOR UPDATE", Long.class, id); // table은 시험이 정한 리터럴(vehicle·part)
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
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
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
}
