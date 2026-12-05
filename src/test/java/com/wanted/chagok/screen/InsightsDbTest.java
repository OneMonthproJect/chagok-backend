package com.wanted.chagok.screen;

import static org.assertj.core.api.Assertions.assertThat;

import com.wanted.chagok.domain.customer.api.CustomerReader;
import com.wanted.chagok.screen.stats.dto.ReportResponse;
import com.wanted.chagok.screen.stats.service.ReportService;
import com.wanted.chagok.screen.target.dto.BriefingResponse;
import com.wanted.chagok.screen.target.service.BriefingService;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * API 57·58 운영 지원 (P1-보완 04)을 실제 MySQL로: 새 집계 쿼리(기간 예약·차량 예약·처리 필요·기간 연락·항목별 기록 수·활성 차량 요약)가
 * 돌고 산식 표대로 세며, 다른 정비소 데이터가 섞이지 않는다(X7 계열). 날짜는 서버 {@code Clock}의 오늘 기준 상대값.
 * 빈 MySQL이 필요하다({@code ./gradlew dbTest}). 테스트 트랜잭션은 롤백한다.
 */
@Tag("db")
@SpringBootTest
@Transactional
class InsightsDbTest {

    @Autowired
    private BriefingService briefingService;

    @Autowired
    private ReportService reportService;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private CustomerReader customerReader;

    @Autowired
    private Clock clock;

    private LocalDate today;
    private long shopA;
    private long shopB;

    @BeforeEach
    void data() {
        today = LocalDate.now(clock);
        shopA = insert("INSERT INTO shop (name, phone, status, created_at) VALUES ('운영A정비소', '02-900-0571', 'ACTIVE', NOW())");
        shopB = insert("INSERT INTO shop (name, phone, status, created_at) VALUES ('운영B정비소', '02-900-0572', 'ACTIVE', NOW())");
        Shop a = shop(shopA, "ins-a");
        Shop b = shop(shopB, "ins-b");

        // A: 어제 완료(차량1) · 이틀 전 취소(차량2) · 어제 아직 예약(처리 필요, 차량1) — 예약은 모두 10일 전에 등록
        reservation(a, a.vehicle1, today.minusDays(1).atTime(10, 0), "COMPLETED");
        reservation(a, a.vehicle2, today.minusDays(2).atTime(11, 0), "CANCELED");
        reservation(a, a.vehicle1, today.minusDays(1).atTime(9, 0), "RESERVED");
        // A 고객: 사흘 전 부재 → 그 뒤 등록된 예약 없음
        jdbc.update("INSERT INTO contact_log (shop_id, customer_id, result, memo, contacted_at, staff_id, created_at) VALUES (?, ?, 'ABSENT', NULL, ?, ?, NOW())",
            shopA, a.customer, today.minusDays(3).atTime(10, 0), a.staff);
        // A 정비 기록: 어제 방문(교체) + 60일 전 방문 → 재방문 고객
        record(a, a.vehicle1, today.minusDays(1), "REPLACE");
        record(a, a.vehicle1, today.minusDays(60), "INSPECT");

        // B: 같은 기간에 취소·예약·연락·기록이 있어도 A 결과에 섞이면 안 된다
        reservation(b, b.vehicle1, today.minusDays(1).atTime(10, 0), "CANCELED");
        reservation(b, b.vehicle2, today.minusDays(1).atTime(9, 0), "RESERVED");
        jdbc.update("INSERT INTO contact_log (shop_id, customer_id, result, memo, contacted_at, staff_id, created_at) VALUES (?, ?, 'CONTACTED', NULL, ?, ?, NOW())",
            shopB, b.customer, today.minusDays(2).atTime(10, 0), b.staff);
        record(b, b.vehicle1, today.minusDays(2), "DECLINE");

        // A의 익명화 고객 차량·비활성 차량: 사흘 전 취소 예약이 있어도 업무 목록·제안에서 빠져야 한다(계약 0장)
        long anonymized = insert("INSERT INTO customer (shop_id, name, phone, consent, status, anonymized_at, created_at, updated_at) "
            + "VALUES (" + shopA + ", '익명', '000-0000-0000', FALSE, 'ANONYMIZED', NOW(), NOW(), NOW())");
        anonymizedVehicle = insert("INSERT INTO vehicle (shop_id, customer_id, plate_number, model, created_at, updated_at) VALUES ("
            + shopA + ", " + anonymized + ", 'ins-anon', '아반떼', NOW(), NOW())");
        inactiveVehicle = insert("INSERT INTO vehicle (shop_id, customer_id, plate_number, model, active, created_at, updated_at) VALUES ("
            + shopA + ", " + a.customer + ", 'ins-off', '아반떼', FALSE, NOW(), NOW())");
        reservation(a, anonymizedVehicle, today.minusDays(3).atTime(10, 0), "CANCELED");
        reservation(a, inactiveVehicle, today.minusDays(3).atTime(11, 0), "CANCELED");
    }

    private long anonymizedVehicle;
    private long inactiveVehicle;

    @Test
    @DisplayName("58: 실제 쿼리로 예약·상태·취소율·방문·재방문·연락·항목별 기록을 세고, B 정비소 데이터는 없다")
    void reportCountsOnlyOwnShop() {
        ReportResponse report = reportService.report(shopA, today.minusDays(6), today);

        // 예약 집계에는 익명화·비활성 차량의 취소 2건도 들어간다(이력) — 5건 중 취소 3
        assertThat(report.reservations().total()).isEqualTo(5);
        assertThat(report.reservations().byStatus()).containsEntry("COMPLETED", 1L).containsEntry("CANCELED", 3L).containsEntry("RESERVED", 1L);
        assertThat(report.reservations().cancelRate()).isEqualTo(0.6);
        assertThat(report.visits()).isEqualTo(new ReportResponse.Visits(1, 1, 1, 1, 1.0));
        assertThat(report.contacts().total()).isEqualTo(1);
        assertThat(report.contacts().byResult()).containsEntry("ABSENT", 1L).containsEntry("CONTACTED", 0L);
        assertThat(report.contacts().contactedCustomers()).isEqualTo(1);
        // 취소 후 미재예약 목록은 활성 고객의 활성 차량만(57과 같은 정의) — 익명화·비활성 차량은 빠진다
        assertThat(report.canceledNotRebooked().count()).isEqualTo(1);
        assertThat(report.canceledNotRebooked().items()).extracting(ReportResponse.CanceledItem::vehicleId)
            .doesNotContain(anonymizedVehicle, inactiveVehicle);
        assertThat(report.byItem()).singleElement().satisfies(item -> {
            assertThat(item.total()).isEqualTo(1);
            assertThat(item.byType()).containsEntry("REPLACE", 1L).containsEntry("DECLINE", 0L);
        });
        assertThat(report.byAssignee()).singleElement().satisfies(a -> assertThat(a.reservations()).isEqualTo(2));
        // 노쇼율 분모 = 예약 시각이 지난 취소 아닌 예약(어제 완료·어제 예약) — 화면의 「표본 적음(n건)」 재료
        assertThat(report.reservations().pastReservations()).isEqualTo(2);

        ReportResponse other = reportService.report(shopB, today.minusDays(6), today);
        assertThat(other.reservations().total()).isEqualTo(2);
        assertThat(other.contacts().byResult()).containsEntry("CONTACTED", 1L).containsEntry("ABSENT", 0L);
    }

    @Test
    @DisplayName("57: 처리 필요·연락 후 미예약·취소 후 미재예약이 실제 쿼리로 나오고, B 정비소의 처리 필요·취소는 섞이지 않는다")
    void briefingOnlyOwnShop() {
        BriefingResponse briefing = briefingService.getBriefing(shopA);
        Map<String, BriefingResponse.Task> tasks = briefing.tasks().stream()
            .collect(Collectors.toMap(BriefingResponse.Task::key, t -> t));

        assertThat(tasks.get("PAST_DUE_RESERVATION").count()).isEqualTo(1);
        assertThat(tasks.get("CONTACTED_NO_RESERVATION").count()).isEqualTo(1);
        assertThat(tasks.get("CANCELED_NOT_REBOOKED").count()).isEqualTo(1); // 익명화·비활성 차량 취소는 빠진다
        assertThat(tasks.get("CANCELED_NOT_REBOOKED").items()).extracting(BriefingResponse.TaskItem::vehicleId)
            .doesNotContain(anonymizedVehicle, inactiveVehicle);
        assertThat(tasks.get("CANCELED_NOT_REBOOKED").items()).singleElement()
            .satisfies(i -> assertThat(i.date()).isEqualTo(today.minusDays(2)));
        assertThat(briefing.distinctCustomerCount()).isEqualTo(1);
        assertThat(briefing.slots().days()).hasSize(7);
    }

    @Test
    @DisplayName("P2-E2 57 확장: 오늘 상태 5개·오늘 연락·노쇼 후 미예약(재예약·연락·31일 전 제외)·재고 요약(사용 안 함 제외, OUT·LOW 경계)·"
        + "7일 휴무(정기·임시)가 실제 쿼리로 나오고 B 정비소 것은 섞이지 않는다")
    void briefingExtensionOnlyOwnShop() {
        Shop a = existingShop(shopA);
        Shop b = existingShop(shopB);
        // 오늘: A 완료 1·취소 1, 오늘 연락 1 / B 오늘 예약·노쇼·연락은 A에 섞이면 안 된다
        reservation(a, a.vehicle1, today.atTime(0, 30), "COMPLETED");
        reservation(a, a.vehicle2, today.atTime(23, 0), "CANCELED");
        contact(shopA, a.customer, today.atTime(0, 5), a.staff);
        reservation(b, b.vehicle2, today.atTime(10, 0), "RESERVED");
        reservation(b, b.vehicle1, today.minusDays(1).atTime(10, 0), "NO_SHOW");
        contact(shopB, customerOf(vehicleOfNewCustomer(shopB, "b-other")), today.atTime(0, 5), b.staff); // 노쇼 고객이 아닌 B 고객

        // A 노쇼: 그대로 남음 / 뒤에 연락 / 뒤에 예약 등록 / 31일 전(범위 밖)
        long kept = vehicleOfNewCustomer(shopA, "ns-keep");
        reservation(a, kept, today.minusDays(5).atTime(10, 0), "NO_SHOW");
        long contactedVehicle = vehicleOfNewCustomer(shopA, "ns-contact");
        reservation(a, contactedVehicle, today.minusDays(4).atTime(10, 0), "NO_SHOW");
        contact(shopA, customerOf(contactedVehicle), today.minusDays(3).atTime(10, 0), a.staff);
        long rebookedVehicle = vehicleOfNewCustomer(shopA, "ns-rebook");
        reservation(a, rebookedVehicle, today.minusDays(6).atTime(10, 0), "NO_SHOW");
        jdbc.update("INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, assignee_staff_id, created_by_staff_id, created_at, updated_at) "
            + "VALUES (?, ?, ?, 'RESERVED', ?, ?, NOW(), NOW())", shopA, rebookedVehicle, today.plusDays(3).atTime(10, 0), a.staff, a.staff);
        long oldVehicle = vehicleOfNewCustomer(shopA, "ns-old");
        reservation(a, oldVehicle, today.minusDays(30).atTime(10, 0), "NO_SHOW");
        // 경계(자가 점검): 29일 전(범위 안 끝)은 남음 / 노쇼 날짜 뒤 방문이 있으면 빠짐 / 비활성 고객의 노쇼는 빠짐
        long edgeVehicle = vehicleOfNewCustomer(shopA, "ns-edge");
        reservation(a, edgeVehicle, today.minusDays(29).atTime(10, 0), "NO_SHOW");
        long visitedVehicle = vehicleOfNewCustomer(shopA, "ns-visit");
        reservation(a, visitedVehicle, today.minusDays(7).atTime(10, 0), "NO_SHOW");
        record(a, visitedVehicle, today.minusDays(2), "REPLACE");
        long inactiveVehicle = vehicleOfNewCustomer(shopA, "ns-inactive");
        reservation(a, inactiveVehicle, today.minusDays(3).atTime(10, 0), "NO_SHOW");
        jdbc.update("UPDATE customer SET status = 'INACTIVE' WHERE id = ?", customerOf(inactiveVehicle));

        // 재고: A 품절 1·부족 2(현재고 = 안전재고 포함)·정상 1(안전재고 0이면 부족 없음)·사용 안 함 품절 1 / B 품절 1
        part(shopA, "P-1", 0, 2, true);
        part(shopA, "P-2", 1, 2, true);
        part(shopA, "P-3", 2, 2, true);
        part(shopA, "P-4", 1, 0, true);
        part(shopA, "P-5", 0, 2, false);
        part(shopB, "P-1", 0, 1, true);

        // 운영시간: A만 일요일 정기 휴무 + 모레 임시 휴무. B는 미설정
        for (java.time.DayOfWeek d : java.time.DayOfWeek.values()) {
            boolean closed = d == java.time.DayOfWeek.SUNDAY;
            jdbc.update("INSERT INTO shop_business_hours (shop_id, weekday, closed, open_time, close_time, break_start, break_end, created_at, updated_at) "
                + "VALUES (?, ?, ?, ?, ?, NULL, NULL, NOW(), NOW())", shopA, d.name(), closed,
                closed ? null : java.sql.Time.valueOf("09:00:00"), closed ? null : java.sql.Time.valueOf("18:00:00"));
        }
        jdbc.update("INSERT INTO shop_closure (shop_id, closure_date, reason, created_at) VALUES (?, ?, '공사', NOW())", shopA, today.plusDays(2));

        BriefingResponse briefing = briefingService.getBriefing(shopA);
        Map<String, BriefingResponse.Task> tasks = briefing.tasks().stream()
            .collect(Collectors.toMap(BriefingResponse.Task::key, t -> t));

        assertThat(briefing.today().byStatus()).containsEntry("COMPLETED", 1).containsEntry("CANCELED", 1)
            .containsEntry("RESERVED", 0).containsEntry("IN_PROGRESS", 0).containsEntry("NO_SHOW", 0);
        assertThat(briefing.today().contacts()).isEqualTo(1);
        assertThat(tasks.get("TODAY_RESERVATIONS").count()).isEqualTo(1);
        assertThat(tasks.get("NO_SHOW_NOT_FOLLOWED").items()).extracting(BriefingResponse.TaskItem::vehicleId).containsExactly(kept, edgeVehicle);
        assertThat(tasks.get("NO_SHOW_NOT_FOLLOWED").items().get(0).date()).isEqualTo(today.minusDays(5));
        assertThat(briefing.inventory()).isEqualTo(new BriefingResponse.Inventory(4, 1, 2));
        java.time.LocalDate sunday = today.plusDays(1).with(java.time.temporal.TemporalAdjusters.nextOrSame(java.time.DayOfWeek.SUNDAY));
        assertThat(briefing.slots().days()).filteredOn(BriefingResponse.Day::closed).extracting(BriefingResponse.Day::date)
            .containsExactlyInAnyOrder(java.util.stream.Stream.of(today.plusDays(2), sunday).distinct().toArray(java.time.LocalDate[]::new));
        assertThat(briefing.slots().lowest()).doesNotContain(today.plusDays(2), sunday);

        BriefingResponse other = briefingService.getBriefing(shopB);
        assertThat(other.today().byStatus()).containsEntry("RESERVED", 1).containsEntry("COMPLETED", 0).containsEntry("CANCELED", 0);
        assertThat(other.today().contacts()).isEqualTo(1);
        assertThat(other.inventory()).isEqualTo(new BriefingResponse.Inventory(1, 1, 0));
        assertThat(other.slots().days()).noneMatch(BriefingResponse.Day::closed);
        assertThat(other.tasks().stream().filter(t -> t.key().equals("NO_SHOW_NOT_FOLLOWED")).findFirst().orElseThrow().items())
            .extracting(BriefingResponse.TaskItem::vehicleId).containsExactly(b.vehicle1);
    }

    @Test
    @DisplayName("PM #315 ③: 58 제안 R3 고객 수 = 57 CONTACTED_NO_RESERVATION 건수, 가장 최근 연락이 거부(REFUSED)인 고객은 둘 다에서 빠진다(D3 재현)")
    void suggestionR3EqualsBriefingList() {
        long refused = insert("INSERT INTO customer (shop_id, name, phone, consent, status, created_at, updated_at) VALUES ("
            + shopA + ", '거부고객', '010-0000-0333', TRUE, 'ACTIVE', NOW(), NOW())");
        insert("INSERT INTO vehicle (shop_id, customer_id, plate_number, model, created_at, updated_at) VALUES ("
            + shopA + ", " + refused + ", 'ins-ref', '쏘나타', NOW(), NOW())");
        long staff = jdbc.queryForObject("SELECT id FROM staff WHERE shop_id = ? LIMIT 1", Long.class, shopA);
        jdbc.update("INSERT INTO contact_log (shop_id, customer_id, result, memo, contacted_at, staff_id, created_at) VALUES (?, ?, 'REFUSED', NULL, ?, ?, NOW())",
            shopA, refused, today.minusDays(1).atTime(10, 0), staff);

        BriefingResponse.Task contacted = briefingService.getBriefing(shopA).tasks().stream()
            .filter(t -> t.key().equals("CONTACTED_NO_RESERVATION")).findFirst().orElseThrow();
        ReportResponse report = reportService.report(shopA, today.minusDays(6), today);
        ReportResponse.Suggestion r3 = report.suggestions().stream().filter(s -> s.id().equals("R3")).findFirst().orElseThrow();

        assertThat(contacted.count()).isEqualTo(1);
        assertThat(contacted.items()).extracting(BriefingResponse.TaskItem::customerId).doesNotContain(refused);
        assertThat(r3.evidence()).containsEntry("customers", (long) contacted.count());
        assertThat(report.contacts().byResult()).containsEntry("REFUSED", 1L);   // 기간 연락 결과에는 거부도 그대로 센다
        assertThat(report.suggestions()).extracting(ReportResponse.Suggestion::id).containsOnly("R2", "R3");
    }

    @Test
    @DisplayName("P2-E3 격리(L3): findVehicleRefs는 다른 정비소 차량 id를 섞어 넘겨도 그 정비소 차량만, 빈 입력은 빈 Map / 58 차량 지표에 B 정비소 번호판이 없다")
    void vehicleRefsIsolation() {
        long a1 = jdbc.queryForObject("SELECT id FROM vehicle WHERE plate_number = 'ins-a-1'", Long.class);
        long b1 = jdbc.queryForObject("SELECT id FROM vehicle WHERE plate_number = 'ins-b-1'", Long.class);

        assertThat(customerReader.findVehicleRefs(shopA, java.util.List.of(a1, b1))).containsOnlyKeys(a1);
        assertThat(customerReader.findVehicleRefs(shopA, java.util.List.of(a1, b1)).get(a1).model()).isEqualTo("아반떼");
        assertThat(customerReader.findVehicleRefs(shopB, java.util.List.of(a1))).isEmpty();
        assertThat(customerReader.findVehicleRefs(shopA, java.util.List.of())).isEmpty();

        ReportResponse report = reportService.report(shopA, today.minusDays(29), today);
        assertThat(report.vehicles().top()).allSatisfy(t -> assertThat(t.plateNumber()).doesNotStartWith("ins-b"));
        assertThat(report.maintenance().repeatReplacements().items()).allSatisfy(i -> assertThat(i.plateNumber()).doesNotStartWith("ins-b"));
        assertThat(report.vehicles().makerFuel()).isEqualTo("NOT_AVAILABLE");
    }

    @Test
    @DisplayName("P2-E2 비교: 직전 기간 방문·연락·예약도 A 정비소만 센다(B의 직전 기간 데이터가 섞이지 않음) / 이번 기간 노쇼율은 지난 예약이 분모")
    void comparisonPreviousPeriodOnlyOwnShop() {
        // B: A의 직전 기간(today-13 ~ today-7)에 방문·연락·예약 — A 비교의 previous에 들어가면 안 된다
        Shop b = new Shop(jdbc.queryForObject("SELECT id FROM staff WHERE shop_id = ? LIMIT 1", Long.class, shopB),
            jdbc.queryForObject("SELECT id FROM customer WHERE shop_id = ? LIMIT 1", Long.class, shopB),
            jdbc.queryForObject("SELECT MIN(id) FROM vehicle WHERE shop_id = ?", Long.class, shopB), 0,
            jdbc.queryForObject("SELECT id FROM service_item WHERE shop_id = ? LIMIT 1", Long.class, shopB));
        record(b, b.vehicle1, today.minusDays(10), "REPLACE");
        jdbc.update("INSERT INTO contact_log (shop_id, customer_id, result, memo, contacted_at, staff_id, created_at) VALUES (?, ?, 'CONTACTED', NULL, ?, ?, NOW())",
            shopB, b.customer, today.minusDays(10).atTime(10, 0), b.staff);
        reservation(b, b.vehicle1, today.minusDays(10).atTime(10, 0), "COMPLETED");

        ReportResponse report = reportService.report(shopA, today.minusDays(6), today);
        Map<String, ReportResponse.Comparison> cmp = report.comparison().stream()
            .collect(Collectors.toMap(ReportResponse.Comparison::key, c -> c));

        assertThat(cmp.get("VISITS").previous().longValue()).isZero();
        assertThat(cmp.get("CONTACTS").previous().longValue()).isZero();
        assertThat(cmp.get("RESERVATIONS").previous().longValue()).isZero();
        // 이번 기간 노쇼율: 노쇼 0 / 지난 예약 2(어제 완료·어제 예약) — 분모 5 미만이라 비교하지 않는다
        ReportResponse.Comparison noShow = cmp.get("NO_SHOW_RATE");
        assertThat(noShow.current().doubleValue()).isZero();
        assertThat(noShow.currentBase()).isEqualTo(2);
        assertThat(noShow.previousBase()).isZero();
        assertThat(noShow.comparable()).isFalse();
        assertThat(noShow.direction()).isNull();
    }

    @Test
    @DisplayName("P2-E2 비교: 기간이 날짜 하한(1000-01-01)에 붙어 직전 기간이 그 아래로 내려가도 500 없이 0건으로 답한다")
    void comparisonNearDateLowerBound() {
        ReportResponse report = reportService.report(shopA, LocalDate.of(1000, 1, 1), LocalDate.of(1000, 12, 31));

        assertThat(report.previousPeriod().to()).isEqualTo(LocalDate.of(999, 12, 31));
        assertThat(report.reservations().total()).isZero();
        assertThat(report.comparison()).allSatisfy(c -> assertThat(c.direction()).isIn(null, "SAME"));
    }

    @Test
    @DisplayName("58 영업시간 기준(E1 연동): 그날 적용된 운영시간(변경 이력)·지난 임시 휴무로 판정, 저장 전은 모름, 다른 정비소 운영시간·예약 안 섞임")
    void businessHoursUsesHistoryOfThatDay() {
        jdbc.update("INSERT INTO shop (name, phone, status, created_at, hours_effective_from) VALUES ('운영C정비소', '02-900-0573', 'ACTIVE', NOW(), ?)",
            today.minusDays(13));
        long shopC = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        Shop c = shop(shopC, "ins-c");
        // 지금 운영시간: 월~토 09:00-18:00, 일 휴무
        for (java.time.DayOfWeek d : java.time.DayOfWeek.values()) {
            boolean closed = d == java.time.DayOfWeek.SUNDAY;
            jdbc.update("INSERT INTO shop_business_hours (shop_id, weekday, closed, open_time, close_time, break_start, break_end, created_at, updated_at) "
                + "VALUES (?, ?, ?, ?, ?, NULL, NULL, NOW(), NOW())", shopC, d.name(), closed,
                closed ? null : java.sql.Time.valueOf("09:00:00"), closed ? null : java.sql.Time.valueOf("18:00:00"));
        }
        // X 요일은 처음에 10:00-19:00이었다가 5일 전에 09:00-18:00으로 바뀜 — X 날짜는 그때 값(10~19)으로 판정해야 한다
        LocalDate x = today.minusDays(10).getDayOfWeek() == java.time.DayOfWeek.SUNDAY ? today.minusDays(9) : today.minusDays(10);
        String field = "businessHours." + x.getDayOfWeek().name();
        changeLog(shopC, c.staff, field, null, "10:00-19:00", today.minusDays(13).atTime(9, 0));
        changeLog(shopC, c.staff, field, "10:00-19:00", "09:00-18:00", today.minusDays(5).atTime(9, 0));
        LocalDate y = today.minusDays(2); // 지난 임시 휴무(지난 날짜는 지울 수 없어 이력이다)
        jdbc.update("INSERT INTO shop_closure (shop_id, closure_date, reason, created_at) VALUES (?, ?, '공사', NOW())", shopC, y);
        LocalDate sunday = today.minusDays(12).with(java.time.temporal.TemporalAdjusters.nextOrSame(java.time.DayOfWeek.SUNDAY));

        // 격리용 D: 운영시간 설정됨, 같은 X 요일 이력(다른 값)과 C 기간 안 X 날짜의 임시 휴무 — shopId 조건이 빠지면 C의 X 판정이 바뀐다
        jdbc.update("INSERT INTO shop (name, phone, status, created_at, hours_effective_from) VALUES ('운영D정비소', '02-900-0574', 'ACTIVE', NOW(), ?)",
            today.minusDays(30));
        long shopD = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        Shop dShop = shop(shopD, "ins-d");
        for (java.time.DayOfWeek d : java.time.DayOfWeek.values()) {
            jdbc.update("INSERT INTO shop_business_hours (shop_id, weekday, closed, open_time, close_time, break_start, break_end, created_at, updated_at) "
                + "VALUES (?, ?, FALSE, '07:00:00', '08:00:00', NULL, NULL, NOW(), NOW())", shopD, d.name());
        }
        changeLog(shopD, dShop.staff, field, null, "07:00-08:00", today.minusDays(30).atTime(9, 0));
        changeLog(shopD, dShop.staff, field, "07:00-08:00", "07:00-08:00 휴게 07:30-08:00", today.minusDays(12).atTime(9, 0));
        changeLog(shopD, dShop.staff, field, "07:00-08:00 휴게 07:30-08:00", "07:00-08:00", today.minusDays(4).atTime(9, 0));
        jdbc.update("INSERT INTO shop_closure (shop_id, closure_date, reason, created_at) VALUES (?, ?, '공사', NOW())", shopD, x);

        reservation(c, c.vehicle1, x.atTime(18, 30), "COMPLETED"); // 그때 운영시간 안(지금 값이면 밖)
        reservation(c, c.vehicle2, x.atTime(9, 30), "COMPLETED");  // 그때 운영시간 밖(지금 값이면 안)
        reservation(c, c.vehicle1, x.atTime(10, 0), "CANCELED");   // 취소는 세지 않음
        reservation(c, c.vehicle2, y.atTime(10, 0), "NO_SHOW");    // 임시 휴무
        reservation(c, c.vehicle1, sunday.atTime(10, 0), "COMPLETED"); // 정기 휴무
        reservation(c, c.vehicle2, today.minusDays(20).atTime(10, 0), "COMPLETED"); // 저장 전 → 모름

        ReportResponse report = reportService.report(shopC, today.minusDays(20), today);
        ReportResponse.BusinessHours b = report.businessHours();
        assertThat(b.configured()).isTrue();
        assertThat(b.effectiveFrom()).isEqualTo(today.minusDays(13));
        assertThat(b.knownDays()).isEqualTo(14);
        assertThat(b.unknownDays()).isEqualTo(7);
        assertThat(b.closureDays()).isEqualTo(1);
        long sundays = java.util.stream.Stream.iterate(today.minusDays(13), d -> !d.isAfter(today), d -> d.plusDays(1))
            .filter(d -> d.getDayOfWeek() == java.time.DayOfWeek.SUNDAY && !d.equals(y)).count();
        assertThat(b.regularClosedDays()).isEqualTo(sundays);
        assertThat(b.openDays()).isEqualTo(14 - 1 - (int) sundays);
        assertThat(b.reservationsBySlot()).containsExactly(Map.entry("IN_HOURS", 1L), Map.entry("BREAK", 0L), Map.entry("OUTSIDE_HOURS", 1L),
            Map.entry("CLOSED_DAY", 1L), Map.entry("CLOSURE", 1L), Map.entry("UNKNOWN", 1L));
        // 합 = 취소 제외 예약 수 = 기존 요일 칸 합(기존 칸 뜻은 그대로)
        assertThat(report.byWeekday().stream().mapToLong(ReportResponse.WeekdayCount::count).sum()).isEqualTo(5);
        assertThat(b.byWeekday()).filteredOn(w -> w.weekday().equals(x.getDayOfWeek().name()))
            .singleElement().satisfies(w -> assertThat(w.count()).isEqualTo(2));
        // X 요일 18시는 그때(10~19)만 열려 있었다 — 바뀐 뒤 날짜는 닫힘
        assertThat(b.openHours()).filteredOn(h -> h.weekday().equals(x.getDayOfWeek().name()) && h.hour() == 18)
            .singleElement().satisfies(h -> assertThat(h.openDays()).isEqualTo(1));
        assertThat(report.summaries()).filteredOn(sm -> sm.chart().equals("BUSINESS_HOURS")).singleElement()
            .satisfies(sm -> assertThat(sm.sentences().get(1)).isEqualTo("그날 운영시간 밖에 잡힌 예약이 3건 있습니다(영업시간 밖 1건 · 휴무일 2건)."));

        // 다른 정비소 D: C의 휴무(y)가 섞이지 않고 자기 휴무(x)만, C는 위 단언으로 D의 이력·휴무가 섞이지 않음을 확인했다
        ReportResponse.BusinessHours d = reportService.report(shopD, today.minusDays(20), today).businessHours();
        assertThat(d.closureDays()).isEqualTo(1);
        assertThat(d.knownDays()).isEqualTo(21);
        assertThat(d.openHours()).allSatisfy(h -> assertThat(h.hour()).isEqualTo(7));

        // 다른 정비소: A는 운영시간 미설정 — C의 운영시간·이력·휴무가 섞이지 않는다
        ReportResponse.BusinessHours other = reportService.report(shopA, today.minusDays(20), today).businessHours();
        assertThat(other.configured()).isFalse();
        assertThat(other.knownDays()).isZero();
        assertThat(other.reservationsBySlot().get("UNKNOWN"))
            .isEqualTo(reportService.report(shopA, today.minusDays(20), today).byWeekday().stream().mapToLong(ReportResponse.WeekdayCount::count).sum());
    }

    private void changeLog(long shopId, long staff, String field, String before, String after, LocalDateTime at) {
        jdbc.update("INSERT INTO shop_change_log (shop_id, actor_type, actor_id, field, before_value, after_value, created_at) VALUES (?, 'STAFF', ?, ?, ?, ?, ?)",
            shopId, staff, field, before, after, at);
    }

    private record Shop(long staff, long customer, long vehicle1, long vehicle2, long item) {
    }

    private Shop shop(long shopId, String login) {
        long staff = insert("INSERT INTO staff (shop_id, login_id, password_hash, name, role, created_at) VALUES (" + shopId + ", '" + login + "', 'x', '박사장', 'OWNER', NOW())");
        long customer = insert("INSERT INTO customer (shop_id, name, phone, consent, created_at, updated_at) VALUES (" + shopId + ", '고객', '010-9000-0571', TRUE, NOW(), NOW())");
        long v1 = insert("INSERT INTO vehicle (shop_id, customer_id, plate_number, model, created_at, updated_at) VALUES (" + shopId + ", " + customer + ", '" + login + "-1', '아반떼', NOW(), NOW())");
        long v2 = insert("INSERT INTO vehicle (shop_id, customer_id, plate_number, model, created_at, updated_at) VALUES (" + shopId + ", " + customer + ", '" + login + "-2', '쏘나타', NOW(), NOW())");
        long item = insert("INSERT INTO service_item (shop_id, code, name, cycle_months, cycle_km, active, sort_order, created_at) VALUES (" + shopId + ", 'ENGINE_OIL', '엔진오일', 6, 10000, TRUE, 1, NOW())");
        return new Shop(staff, customer, v1, v2, item);
    }

    private void reservation(Shop shop, long vehicle, LocalDateTime at, String status) {
        LocalDateTime created = today.minusDays(10).atTime(9, 0);
        jdbc.update("INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, assignee_staff_id, created_by_staff_id, created_at, updated_at) "
            + "SELECT shop_id, ?, ?, ?, ?, ?, ?, ? FROM staff WHERE id = ?", vehicle, at, status, shop.staff, shop.staff, created, created, shop.staff);
    }

    private void record(Shop shop, long vehicle, LocalDate date, String type) {
        jdbc.update("INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, record_type, source, staff_id, created_at, updated_at) "
            + "SELECT shop_id, ?, ?, ?, ?, ?, 'SHOP', ?, NOW(), NOW() FROM staff WHERE id = ?",
            vehicle, shop.item, UUID.randomUUID().toString(), date, type, shop.staff, shop.staff);
    }

    /** @BeforeEach가 만든 정비소의 직원·고객·차량 둘 (data()의 지역 변수를 다시 읽는다) */
    private Shop existingShop(long shopId) {
        return new Shop(jdbc.queryForObject("SELECT id FROM staff WHERE shop_id = ? LIMIT 1", Long.class, shopId),
            jdbc.queryForObject("SELECT MIN(id) FROM customer WHERE shop_id = ? AND status = 'ACTIVE'", Long.class, shopId),
            jdbc.queryForObject("SELECT MIN(id) FROM vehicle WHERE shop_id = ?", Long.class, shopId),
            jdbc.queryForObject("SELECT MIN(id) FROM vehicle WHERE shop_id = ? AND id > (SELECT MIN(id) FROM vehicle WHERE shop_id = ?)",
                Long.class, shopId, shopId),
            jdbc.queryForObject("SELECT id FROM service_item WHERE shop_id = ? LIMIT 1", Long.class, shopId));
    }

    private long vehicleOfNewCustomer(long shopId, String plate) {
        long customer = insert("INSERT INTO customer (shop_id, name, phone, consent, status, created_at, updated_at) VALUES ("
            + shopId + ", '노쇼고객', '010-0000-0577', TRUE, 'ACTIVE', NOW(), NOW())");
        return insert("INSERT INTO vehicle (shop_id, customer_id, plate_number, model, created_at, updated_at) VALUES ("
            + shopId + ", " + customer + ", '" + plate + "', '아반떼', NOW(), NOW())");
    }

    private long customerOf(long vehicleId) {
        return jdbc.queryForObject("SELECT customer_id FROM vehicle WHERE id = ?", Long.class, vehicleId);
    }

    private void contact(long shopId, long customerId, LocalDateTime at, long staff) {
        jdbc.update("INSERT INTO contact_log (shop_id, customer_id, result, memo, contacted_at, staff_id, created_at) VALUES (?, ?, 'ABSENT', NULL, ?, ?, NOW())",
            shopId, customerId, at, staff);
    }

    private void part(long shopId, String partNo, int current, int safety, boolean active) {
        jdbc.update("INSERT INTO part (shop_id, part_no, name, category, unit, current_quantity, safety_quantity, active, created_at, updated_at) "
            + "VALUES (?, ?, '엔진오일', 'OIL', 'L', ?, ?, ?, NOW(), NOW())", shopId, partNo, current, safety, active);
    }

    private long insert(String sql) {
        jdbc.update(sql);
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }
}
