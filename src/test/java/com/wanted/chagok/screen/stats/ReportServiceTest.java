package com.wanted.chagok.screen.stats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.wanted.chagok.domain.account.api.StaffReader;
import com.wanted.chagok.domain.contact.api.ContactReader;
import com.wanted.chagok.domain.contact.api.ContactRef;
import com.wanted.chagok.domain.customer.api.CustomerReader;
import com.wanted.chagok.domain.customer.api.VehicleSummary;
import com.wanted.chagok.domain.item.api.ItemReader;
import com.wanted.chagok.domain.item.api.ItemRef;
import com.wanted.chagok.domain.maintenance.api.MaintenanceReader;
import com.wanted.chagok.domain.maintenance.api.RecordCount;
import com.wanted.chagok.domain.reservation.api.CancellationSummary;
import com.wanted.chagok.domain.reservation.api.ReservationReader;
import com.wanted.chagok.domain.reservation.api.ReservationStat;
import com.wanted.chagok.global.config.ClockConfig;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.screen.stats.dto.ReportResponse;
import com.wanted.chagok.screen.stats.service.CustomerStatsService;
import com.wanted.chagok.screen.stats.service.ReportService;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.wanted.chagok.domain.shop.api.BusinessHoursHistory;
import com.wanted.chagok.domain.shop.api.ShopReader;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * API 58 운영 분석 산식 (P1-보완 04, 계약 chagok-docs#317 issuecomment-7344348004). 도메인 api는 가짜(DB 없음). 오늘 = 2026-11-30 15:00(서울),
 * 기간 2026-11-24(월) ~ 2026-11-30(일) 7일, 이전 기간 11-17 ~ 11-23.
 */
class ReportServiceTest {

    private static final long SHOP = 1L;
    private static final LocalDate FROM = LocalDate.of(2026, 11, 24);
    private static final LocalDate TO = LocalDate.of(2026, 11, 30);
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-30T06:00:00Z"), ClockConfig.SEOUL);

    private final ReservationReader reservations = mock(ReservationReader.class);
    private final ContactReader contacts = mock(ContactReader.class);
    private final CustomerReader customers = mock(CustomerReader.class);
    private final MaintenanceReader maintenance = mock(MaintenanceReader.class);
    private final ItemReader items = mock(ItemReader.class);
    private final StaffReader staff = mock(StaffReader.class);
    private final ShopReader shops = mock(ShopReader.class);
    private ReportService service;

    @BeforeEach
    void setUp() {
        service = new ReportService(reservations, contacts, customers, maintenance, items, staff,
            new CustomerStatsService(customers, maintenance), shops, clock);
        when(shops.findHoursHistory(anyLong(), any(), any())).thenReturn(BusinessHoursHistory.NONE);
        when(customers.findVehicleCustomerIds(SHOP)).thenReturn(Map.of());
        when(contacts.findContactsInPeriod(anyLong(), any(), any())).thenReturn(List.of());
        when(maintenance.countRecordsByItemAndType(anyLong(), any(), any())).thenReturn(List.of());
        when(reservations.findStatsInPeriod(anyLong(), any(), any())).thenReturn(List.of());
        when(reservations.summarizeCancellations(anyLong(), any())).thenReturn(new CancellationSummary(0, 0, 0, LEAD_ZERO));
    }

    private static final Map<String, Long> LEAD_ZERO = Map.of("SAME_DAY", 0L, "D1_2", 0L, "D3_7", 0L, "D8_PLUS", 0L);

    @Test
    @DisplayName("취소 시각 지표(㉑): reservation 집계를 그대로 옮기고 14일 안 재예약 비율만 더한다 — 분모 withTime, 0이면 null")
    void cancellationsBlock() {
        Map<String, Long> lead = Map.of("SAME_DAY", 1L, "D1_2", 2L, "D3_7", 0L, "D8_PLUS", 1L);
        when(reservations.summarizeCancellations(anyLong(), any())).thenReturn(new CancellationSummary(4, 3, 1, lead));

        ReportResponse.Cancellations c = service.report(SHOP, null, null).cancellations();

        assertThat(c.withTime()).isEqualTo(4);
        assertThat(c.withoutTime()).isEqualTo(3);
        assertThat(c.rebookedWithin14Days()).isEqualTo(1);
        assertThat(c.rebookedWithin14DaysRate()).isEqualTo(0.25);
        assertThat(c.leadTime()).isEqualTo(lead);

        when(reservations.summarizeCancellations(anyLong(), any())).thenReturn(new CancellationSummary(0, 2, 0, LEAD_ZERO));
        assertThat(service.report(SHOP, null, null).cancellations().rebookedWithin14DaysRate()).isNull();
    }

    private static ReservationStat r(long id, long vehicle, String at, String status, long assignee) {
        LocalDateTime time = LocalDateTime.parse(at);
        return new ReservationStat(id, vehicle, time, status, assignee, time.minusDays(5));
    }

    private void period(List<ReservationStat> current, List<ReservationStat> previous) {
        when(reservations.findStatsInPeriod(SHOP, FROM.atStartOfDay(), TO.plusDays(1).atStartOfDay())).thenReturn(current);
        when(reservations.findStatsInPeriod(SHOP, LocalDate.of(2026, 11, 17).atStartOfDay(), FROM.atStartOfDay())).thenReturn(previous);
    }

    @Test
    @DisplayName("데이터가 없으면 건수 0, 비율은 모두 null(0%가 아님), 제안 없음")
    void emptyGivesZeroCountsAndNullRates() {
        ReportResponse report = service.report(SHOP, FROM, TO);

        assertThat(report.period()).isEqualTo(new ReportResponse.Period(FROM, TO, 7));
        assertThat(report.previousPeriod()).isEqualTo(new ReportResponse.Period(LocalDate.of(2026, 11, 17), LocalDate.of(2026, 11, 23), 7));
        assertThat(report.reservations().total()).isZero();
        assertThat(report.reservations().byStatus()).containsOnlyKeys("RESERVED", "IN_PROGRESS", "COMPLETED", "CANCELED", "NO_SHOW");
        assertThat(report.reservations().cancelRate()).isNull();
        assertThat(report.reservations().byStatusRate()).containsOnlyKeys("RESERVED", "IN_PROGRESS", "COMPLETED", "CANCELED", "NO_SHOW")
            .allSatisfy((k, v) -> assertThat(v).isNull()); // 분모 0 → 비율 null(0%가 아님)
        assertThat(report.reservations().noShowRate()).isNull();
        assertThat(report.visits().returningRate()).isNull();
        assertThat(report.reservations().pastReservations()).isZero();
        assertThat(report.contacts().byResult()).hasSize(6);
        assertThat(report.suggestions()).isEmpty();
        assertThat(report.byWeekday()).allSatisfy(w -> assertThat(w.days()).isEqualTo(1));
    }

    @Test
    @DisplayName("예약: 상태별·취소율(취소/전체), 노쇼율 분모는 지난 예약 중 취소 아닌 것, 이전 기간 비교")
    void reservationRates() {
        period(List.of(
            r(1, 1, "2026-11-24T10:00", "COMPLETED", 1),
            r(2, 2, "2026-11-25T10:00", "NO_SHOW", 1),
            r(3, 3, "2026-11-26T10:00", "CANCELED", 1),
            r(4, 4, "2026-11-30T17:00", "RESERVED", 1)),  // 오늘 15시 이후 — 아직 지나지 않음
            List.of(r(9, 9, "2026-11-20T10:00", "CANCELED", 1), r(10, 9, "2026-11-21T10:00", "COMPLETED", 1)));
        when(maintenance.findVisitDates(eq(SHOP), any())).thenReturn(Map.of());
        when(reservations.findCanceledNotRebooked(eq(SHOP), any(), any())).thenReturn(Map.of(3L, r(3, 3, "2026-11-26T10:00", "CANCELED", 1)));
        when(customers.findWorkableVehicleSummaries(eq(SHOP), any())).thenReturn(Map.of(3L, new VehicleSummary(3, "33다0003", 30, "고객30", "010", true)));
        when(staff.findNames(eq(SHOP), any())).thenReturn(Map.of(1L, "박사장"));

        ReportResponse.Reservations stats = service.report(SHOP, FROM, TO).reservations();

        assertThat(stats.total()).isEqualTo(4);
        assertThat(stats.byStatus()).containsEntry("CANCELED", 1L).containsEntry("NO_SHOW", 1L).containsEntry("IN_PROGRESS", 0L);
        assertThat(stats.cancelRate()).isEqualTo(0.25);
        assertThat(stats.noShowRate()).isEqualTo(0.5); // 노쇼 1 / (지난 예약 1·2 — 취소 3 제외, 4는 미래)
        assertThat(stats.previousTotal()).isEqualTo(2);
        assertThat(stats.previousCanceled()).isEqualTo(1);
        assertThat(stats.totalChange()).isEqualTo(2);
        assertThat(stats.byStatusRate()).containsEntry("CANCELED", 0.25).containsEntry("COMPLETED", 0.25).containsEntry("IN_PROGRESS", 0.0);
    }

    @Test
    @DisplayName("요일 평균 = 그 요일 예약(취소 제외) / 기간 안 그 요일 날짜 수, 시간대는 취소 제외 건수")
    void weekdayAndHour() {
        LocalDate from = LocalDate.of(2026, 11, 17); // 화 ~ 다음 주 일, 14일: 화요일 2번
        when(reservations.findStatsInPeriod(SHOP, from.atStartOfDay(), TO.plusDays(1).atStartOfDay())).thenReturn(List.of(
            r(1, 1, "2026-11-17T10:00", "COMPLETED", 1),
            r(2, 2, "2026-11-24T10:30", "COMPLETED", 1),
            r(3, 3, "2026-11-24T14:00", "RESERVED", 1),
            r(4, 4, "2026-11-24T14:00", "CANCELED", 1)));
        when(maintenance.findVisitDates(eq(SHOP), any())).thenReturn(Map.of());
        when(staff.findNames(eq(SHOP), any())).thenReturn(Map.of());

        ReportResponse report = service.report(SHOP, from, TO);

        ReportResponse.WeekdayCount tuesday = report.byWeekday().stream().filter(w -> w.weekday().equals("TUESDAY")).findFirst().orElseThrow();
        assertThat(tuesday.count()).isEqualTo(3);
        assertThat(tuesday.days()).isEqualTo(2);
        assertThat(tuesday.average()).isEqualTo(1.5);
        assertThat(report.byHour()).containsExactly(new ReportResponse.HourCount(10, 2), new ReportResponse.HourCount(14, 1));
        // 요일×시 히트맵(취소 제외, 0 칸 없음), 날짜별 추이(14일 전부, 취소 따로)
        assertThat(report.byWeekdayHour()).containsExactly(new ReportResponse.WeekdayHourCount("TUESDAY", 10, 2),
            new ReportResponse.WeekdayHourCount("TUESDAY", 14, 1));
        assertThat(report.byDay()).hasSize(14);
        assertThat(report.byDay().get(7)).isEqualTo(new ReportResponse.DayCount(LocalDate.of(2026, 11, 24), 2, 1));
        assertThat(report.byDay().get(1)).isEqualTo(new ReportResponse.DayCount(LocalDate.of(2026, 11, 18), 0, 0));
    }

    @Test
    @DisplayName("기간 검사: from > to 400(from), 366일 넘으면 400(from), 생략하면 오늘까지 30일 (P2-E2: 92 → 366)")
    void periodValidation() {
        assertThatThrownBy(() -> service.report(SHOP, TO, FROM))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.fieldErrors()).extracting(f -> f.field()).containsExactly("from"));
        assertThatThrownBy(() -> service.report(SHOP, TO.minusDays(366), TO))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_INPUT));
        assertThat(service.report(SHOP, TO.minusDays(365), TO).period().days()).isEqualTo(366);
        assertThat(service.report(SHOP, null, null).period()).isEqualTo(new ReportResponse.Period(LocalDate.of(2026, 11, 1), TO, 30));
    }

    @Test
    @DisplayName("기간 검사 극단값(PM 리뷰): int로 감기면 30일로 보일 만큼 먼 from·DB 범위 밖 to → 400, 범위 안의 아주 긴 기간도 366일 검사로 400")
    void periodValidationExtremes() {
        // 일수 84 × 2^32 + 29 — int로 자르면 30일로 보이던 값
        LocalDate farPast = TO.minusDays(84L * (1L << 32) + 28);
        assertThatThrownBy(() -> service.report(SHOP, farPast, TO))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.fieldErrors()).extracting(f -> f.field()).containsExactly("from"));
        assertThatThrownBy(() -> service.report(SHOP, TO, LocalDate.of(10000, 1, 1)))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.fieldErrors()).extracting(f -> f.field()).containsExactly("to"));
        // 범위 안(1000-01-01 ~ 9999-12-30)의 가장 긴 기간은 범위 검사를 지나 366일 검사(from)로 400 — 9999-12-31은 범위 검사(to)가 먼저 막는다
        assertThatThrownBy(() -> service.report(SHOP, LocalDate.of(1000, 1, 1), LocalDate.of(9999, 12, 30)))
            .isInstanceOfSatisfying(BusinessException.class, e -> {
                assertThat(e.code()).isEqualTo(ErrorCode.INVALID_INPUT);
                assertThat(e.fieldErrors()).extracting(f -> f.field()).containsExactly("from");
                assertThat(e.fieldErrors().get(0).reason()).contains("366");
            });
        assertThatThrownBy(() -> service.report(SHOP, LocalDate.of(9999, 12, 1), LocalDate.of(9999, 12, 31)))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.fieldErrors()).extracting(f -> f.field()).containsExactly("to"));
    }

    @Test
    @DisplayName("방문·재방문은 30과 같은 산식, 재방문율 = 재방문 고객 / 방문 고객")
    void visitsUseSameRuleAs30() {
        when(customers.findVehicleCustomerIds(SHOP)).thenReturn(Map.of(1L, 10L, 2L, 20L, 3L, 10L));
        when(maintenance.findVisitDates(eq(SHOP), any())).thenReturn(Map.of(
            1L, List.of(LocalDate.of(2026, 11, 25), LocalDate.of(2026, 10, 1)),
            2L, List.of(LocalDate.of(2026, 11, 26)),
            3L, List.of(LocalDate.of(2026, 11, 27))));
        when(customers.countRegistered(any(Long.class), any(), any())).thenReturn(0L);

        ReportResponse.Visits visits = service.report(SHOP, FROM, TO).visits();
        long returning30 = new CustomerStatsService(customers, maintenance).stats(SHOP, FROM, TO).returningCustomers();

        assertThat(visits).isEqualTo(new ReportResponse.Visits(3, 3, 2, 1, 0.5));
        assertThat(visits.returningCustomers()).isEqualTo(returning30);
    }

    @Test
    @DisplayName("연락: 결과별 건수·비율과 연락한 고객 수만 — 전환율은 산정하지 않는다(PM 결정 5장 ④). R3 = 57 판정(최근 30일 부재·연락함 + 예약 없음 + 활성)")
    void contactsAndR3UseBriefingRule() {
        LocalDateTime contacted = LocalDateTime.parse("2026-11-24T09:00");
        when(contacts.findContactsInPeriod(SHOP, FROM.atStartOfDay(), TO.plusDays(1).atStartOfDay())).thenReturn(List.of(
            new ContactRef(10, "ABSENT", contacted),
            new ContactRef(10, "RESERVED", contacted.plusHours(2)),
            new ContactRef(20, "CONTACTED", contacted),
            new ContactRef(30, "REFUSED", contacted)));
        // 57과 같은 판정 재료: 연락 쪽 후보(거부·예약함이 마지막인 고객은 contact가 이미 뺌) → 예약 쪽 확인 → 활성 고객
        when(contacts.findRecentNoReservationCandidates(SHOP)).thenReturn(List.of(
            new ContactRef(20, "CONTACTED", contacted), new ContactRef(40, "ABSENT", contacted), new ContactRef(50, "ABSENT", contacted)));
        when(customers.findVehicleCustomerIds(SHOP)).thenReturn(Map.of(2L, 20L, 4L, 40L, 5L, 50L));
        when(customers.findWorkableVehicleSummaries(eq(SHOP), any())).thenReturn(Map.of(   // 고객 50은 비활성
            2L, new VehicleSummary(2, "22나0002", 20, "고객20", "010", true), 4L, new VehicleSummary(4, "44라0004", 40, "고객40", "010", true)));
        when(reservations.findKeysBookedSince(eq(SHOP), any(), any())).thenReturn(Set.of(40L));   // 고객 40은 연락 뒤 예약함

        ReportResponse report = service.report(SHOP, FROM, TO);

        assertThat(report.contacts().total()).isEqualTo(4);
        assertThat(report.contacts().byResult()).containsEntry("ABSENT", 1L).containsEntry("RESERVED", 1L).containsEntry("REFUSED", 1L);
        assertThat(report.contacts().byResultRate()).containsEntry("RESERVED", 0.25);   // 예약함 비율만 제공
        assertThat(report.contacts().contactedCustomers()).isEqualTo(3);
        assertThat(report.suggestions()).singleElement().satisfies(s -> {
            assertThat(s.id()).isEqualTo("R3");
            assertThat(s.evidence()).containsEntry("customers", 1L);   // 고객 20만
            assertThat(s.link()).isEqualTo("CONTACTED_LIST");
        });
    }

    @Test
    @DisplayName("요일·담당 쏠림 같은 문턱 판단 제안(옛 R4·R5)은 만들지 않는다 — 예약이 한 요일·한 담당에 몰려도 제안 없음(PM 결정 5장 ⑥)")
    void noThresholdSuggestions() {
        List<ReservationStat> skewed = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            skewed.add(r(i + 1, i + 1, "2026-11-24T10:00", "COMPLETED", 1)); // 월요일 8건, 담당 1
        }
        skewed.add(r(9, 9, "2026-11-25T10:00", "COMPLETED", 2));
        skewed.add(r(10, 10, "2026-11-26T10:00", "COMPLETED", 2));
        period(skewed, List.of());
        when(staff.findNames(eq(SHOP), any())).thenReturn(Map.of(1L, "박사장", 2L, "김정비"));

        ReportResponse report = service.report(SHOP, FROM, TO);

        assertThat(report.suggestions()).isEmpty();
        assertThat(report.byAssignee()).extracting(ReportResponse.AssigneeCount::reservations).containsExactly(8L, 2L); // 집계는 그대로
    }

    @Test
    @DisplayName("노쇼율 분모 pastReservations = 시각이 지난 취소 아닌 예약 — 4건·5건 경계(화면의 「표본 적음(n건)」은 5 미만)")
    void pastReservationsBoundary() {
        List<ReservationStat> four = new ArrayList<>(List.of(
            r(1, 1, "2026-11-24T10:00", "COMPLETED", 1), r(2, 2, "2026-11-25T10:00", "NO_SHOW", 1),
            r(3, 3, "2026-11-26T10:00", "COMPLETED", 1), r(4, 4, "2026-11-30T14:30", "COMPLETED", 1),  // 오늘 15시 전 — 지남
            r(5, 5, "2026-11-27T10:00", "CANCELED", 1),                                               // 취소는 분모 밖
            r(6, 6, "2026-11-30T15:30", "RESERVED", 1)));                                             // 아직 안 옴
        period(four, List.of());
        when(staff.findNames(eq(SHOP), any())).thenReturn(Map.of(1L, "박사장"));
        ReportResponse.Reservations stats4 = service.report(SHOP, FROM, TO).reservations();
        assertThat(stats4.pastReservations()).isEqualTo(4);
        assertThat(stats4.noShowRate()).isEqualTo(0.25);

        four.add(r(7, 7, "2026-11-28T10:00", "COMPLETED", 1));
        period(four, List.of());
        assertThat(service.report(SHOP, FROM, TO).reservations().pastReservations()).isEqualTo(5);
    }

    @Test
    @DisplayName("항목별 기록 수: 구분 4개 모두 싣고 합계, 13의 순서(sortOrder)")
    void byItem() {
        when(maintenance.countRecordsByItemAndType(SHOP, FROM, TO)).thenReturn(List.of(
            new RecordCount(2, "INSPECT", 3), new RecordCount(1, "REPLACE", 2), new RecordCount(1, "DECLINE", 1)));
        when(items.findItems(eq(SHOP), any())).thenReturn(Map.of(
            1L, new ItemRef(1, "ENGINE_OIL", "엔진오일", 6, 10000, true, 1),
            2L, new ItemRef(2, "AIR_CLEANER", "에어클리너", 12, 15000, true, 2)));

        List<ReportResponse.ItemCount> byItem = service.report(SHOP, FROM, TO).byItem();

        assertThat(byItem).extracting(ReportResponse.ItemCount::name).containsExactly("엔진오일", "에어클리너");
        assertThat(byItem.get(0).total()).isEqualTo(3);
        assertThat(byItem.get(0).byType()).containsExactly(Map.entry("REPLACE", 2L), Map.entry("INSPECT", 0L),
            Map.entry("EXTERNAL", 0L), Map.entry("DECLINE", 1L));
    }

    @Test
    @DisplayName("P2-E2 비교: 직전 같은 길이 기간 — 건수 2건·비율 5%p 문턱, 비율은 두 분모 모두 5 이상일 때만 비교, 요약 10개(2단계 노쇼 포함)·오늘 포함 표시")
    void comparisonAndSummaries() {
        List<ReservationStat> current = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            current.add(r(100 + i, 10 + i, "2026-11-2" + (4 + i % 6) + "T10:00", i < 2 ? "CANCELED" : "COMPLETED", 7));
        }
        List<ReservationStat> previous = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            previous.add(r(200 + i, 30 + i, "2026-11-" + (17 + i) + "T10:00", "COMPLETED", 7));
        }
        period(current, previous);

        ReportResponse report = service.report(SHOP, FROM, TO);

        assertThat(report.includesToday()).isTrue(); // TO = 오늘(11-30)
        Map<String, ReportResponse.Comparison> c = new java.util.HashMap<>();
        report.comparison().forEach(x -> c.put(x.key(), x));
        assertThat(c).containsOnlyKeys("RESERVATIONS", "CANCEL_RATE", "NO_SHOW_RATE", "VISITS", "RETURNING_RATE", "CONTACTS", "RESERVED_RESULT_RATE");
        assertThat(c.get("RESERVATIONS")).isEqualTo(new ReportResponse.Comparison("RESERVATIONS", "COUNT", 8L, 5L, 8, 5, 3L, true, "UP"));
        // 취소율 2/8 = 0.25 vs 0/5 = 0 → 두 분모 8·5 ≥ 5, 차이 0.25 ≥ 0.05 → UP
        assertThat(c.get("CANCEL_RATE").comparable()).isTrue();
        assertThat(c.get("CANCEL_RATE").direction()).isEqualTo("UP");
        assertThat(c.get("CANCEL_RATE").change()).isEqualTo(0.25);
        // 방문·연락 없음 → 비율 null → 비교 안 함
        assertThat(c.get("RETURNING_RATE").comparable()).isFalse();
        assertThat(c.get("RETURNING_RATE").direction()).isNull();
        assertThat(c.get("CONTACTS").direction()).isEqualTo("SAME");
        assertThat(report.summaries()).extracting(ReportResponse.ChartSummary::chart).containsExactly(
            "TREND", "STATUS", "WEEKDAY_HOUR", "VISITS", "CONTACTS", "CANCELED_NOT_REBOOKED", "CANCELLATIONS", "ITEMS", "ASSIGNEES",
            "NO_SHOWS", "MAINTENANCE", "VEHICLE_MODELS", "VEHICLE_BANDS", "BUSINESS_HOURS"); // 2단계 노쇼·E3·E1 연동 요약은 뒤에 붙는다
        assertThat(report.summaries().get(0).sentences()).containsExactly(
            "이 기간 예약은 8건이고, 취소를 뺀 예약이 가장 많았던 날은 11월 24일(1건)입니다.", "직전 7일보다 예약이 3건 늘었습니다.");
    }

    @Test
    @DisplayName("P2-E2 비교: 직전 기간 분모가 4건이면 비율 비교를 하지 않는다(5 미만), 과거 기간이면 includesToday false")
    void rateNotComparableBelowFive() {
        List<ReservationStat> previous = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            previous.add(r(200 + i, 30 + i, "2026-11-" + (17 + i) + "T10:00", i == 0 ? "CANCELED" : "COMPLETED", 7));
        }
        List<ReservationStat> current = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            current.add(r(100 + i, 10 + i, "2026-11-2" + (4 + i) + "T10:00", "COMPLETED", 7));
        }
        period(current, previous);

        ReportResponse report = service.report(SHOP, FROM, TO);
        ReportResponse.Comparison cancel = report.comparison().stream().filter(x -> x.key().equals("CANCEL_RATE")).findFirst().orElseThrow();
        assertThat(cancel.previousBase()).isEqualTo(4);
        assertThat(cancel.comparable()).isFalse();
        assertThat(cancel.direction()).isNull();
        assertThat(cancel.change()).isEqualTo(-0.25); // 값은 싣되 비교 판단은 안 함

        when(reservations.findStatsInPeriod(anyLong(), any(), any())).thenReturn(List.of());
        assertThat(service.report(SHOP, FROM.minusDays(7), TO.minusDays(7)).includesToday()).isFalse();
    }

    @Test
    @DisplayName("P2-E2 비교: 직전 기간 노쇼율 분모도 지금 기준 지난 예약만 — 미래 기간을 고르면 직전 기간의 아직 오지 않은 예약은 빼고 센다")
    void previousNoShowBaseOnlyPast() {
        // 오늘 11-30 15:00. 고른 기간 12-08~12-14 → 직전 기간 12-01~12-07(모두 미래)
        LocalDate from = LocalDate.of(2026, 12, 8);
        LocalDate to = LocalDate.of(2026, 12, 14);
        when(reservations.findStatsInPeriod(SHOP, LocalDate.of(2026, 12, 1).atStartOfDay(), from.atStartOfDay()))
            .thenReturn(List.of(r(1, 1, "2026-12-02T10:00", "RESERVED", 7), r(2, 2, "2026-12-03T10:00", "RESERVED", 7)));

        ReportResponse.Comparison noShow = service.report(SHOP, from, to).comparison().stream()
            .filter(x -> x.key().equals("NO_SHOW_RATE")).findFirst().orElseThrow();
        assertThat(noShow.previousBase()).isZero();
        assertThat(noShow.previous()).isNull();
    }

    @Test
    @DisplayName("P2-E2 2단계 연결: 노쇼 뒤 14일 지나 재예약·방문·연락 없는 활성 차량 → noShows.notRecovered·R6(우선 1), 비활성 차량은 목록에서 뺀다")
    void noShowRecoveryWiring() {
        // 오늘 11-30. 기간 11-01~11-30. 노쇼 2건(차량 1·2), 둘 다 노쇼+14일이 지남. 차량 2는 비활성(활성 목록에 없음)
        LocalDate from = LocalDate.of(2026, 11, 1);
        ReservationStat n1 = new ReservationStat(1, 1, LocalDateTime.parse("2026-11-03T10:00"), "NO_SHOW", 7, LocalDateTime.parse("2026-10-30T09:00"), null);
        ReservationStat n2 = new ReservationStat(2, 2, LocalDateTime.parse("2026-11-04T10:00"), "NO_SHOW", 7, LocalDateTime.parse("2026-10-30T09:00"), null);
        when(reservations.findStatsInPeriod(SHOP, from.atStartOfDay(), TO.plusDays(1).atStartOfDay())).thenReturn(List.of(n1, n2));
        when(reservations.findStatsByVehicleIds(eq(SHOP), any())).thenReturn(List.of(n1, n2));
        when(maintenance.findVisitDates(eq(SHOP), any())).thenReturn(Map.of());
        when(customers.findVehicleCustomerIds(SHOP)).thenReturn(Map.of(1L, 10L, 2L, 20L));
        when(customers.findWorkableVehicleSummaries(eq(SHOP), any())).thenReturn(Map.of(1L, new VehicleSummary(1, "11가0001", 10, "고객10", "010", true)));

        ReportResponse report = service.report(SHOP, from, TO);

        assertThat(report.noShows().count()).isEqualTo(2);
        assertThat(report.noShows().firstVisitPlanned()).isEqualTo(2);
        assertThat(report.noShows().notRecovered().count()).isEqualTo(1);
        assertThat(report.noShows().notRecovered().items()).extracting(ReportResponse.NoShowItem::plateNumber).containsExactly("11가0001");
        assertThat(report.noShows().visitedWithin30Days()).isEqualTo(new ReportResponse.Recovery(0, 0, null, 2)); // 30일 아직
        assertThat(report.noShows().rebookedWithin14Days()).isEqualTo(new ReportResponse.Recovery(2, 0, 0.0, 0));
        assertThat(report.suggestions()).extracting(ReportResponse.Suggestion::id).first().isEqualTo("R6");
        assertThat(report.byWeekdayHourOutcome()).allSatisfy(c -> assertThat(c.noShow()).isEqualTo(1));
        assertThat(report.summaries().get(9).suggestionIds()).containsExactly("R6");
    }

    @Test
    @DisplayName("P2-E2 2단계 읽기 범위: 반복 횟수는 (오늘 − 12개월) 00:00부터 상한 없이, 앞으로 예약은 지금 ~ 7일 뒤 끝 — 모두 이 정비소로만 읽는다")
    void readRangesAndShop() {
        service.report(SHOP, FROM, TO);

        org.mockito.Mockito.verify(reservations).findStatsInPeriod(SHOP, LocalDate.of(2025, 11, 30).atStartOfDay(), LocalDate.of(9999, 12, 31).atStartOfDay());
        org.mockito.Mockito.verify(reservations).findStatsInPeriod(SHOP, LocalDateTime.of(2026, 11, 30, 15, 0), LocalDate.of(2026, 12, 8).atStartOfDay());
        org.mockito.Mockito.verify(contacts, org.mockito.Mockito.atLeastOnce()).findContactsInPeriod(eq(SHOP), any(), any());
        org.mockito.Mockito.verify(reservations, org.mockito.Mockito.never()).findStatsInPeriod(org.mockito.ArgumentMatchers.longThat(id -> id != SHOP), any(), any());
        org.mockito.Mockito.verify(reservations, org.mockito.Mockito.never()).findStatsByVehicleIds(org.mockito.ArgumentMatchers.longThat(id -> id != SHOP), any());
        org.mockito.Mockito.verify(customers, org.mockito.Mockito.never()).findWorkableVehicleSummaries(org.mockito.ArgumentMatchers.longThat(id -> id != SHOP), any());
    }

    @Test
    @DisplayName("P2-E2 2단계 R6 목록: 최근 12개월 마지막 연락이 연락 거부인 고객의 차량과 익명화(활성 목록에 없음) 차량은 빠진다")
    void notRecoveredExcludesRefusedAndAnonymized() {
        LocalDate from = LocalDate.of(2026, 11, 1);
        ReservationStat n1 = new ReservationStat(1, 1, LocalDateTime.parse("2026-11-03T10:00"), "NO_SHOW", 7, LocalDateTime.parse("2026-10-30T09:00"), null);
        ReservationStat n2 = new ReservationStat(2, 2, LocalDateTime.parse("2026-11-04T10:00"), "NO_SHOW", 7, LocalDateTime.parse("2026-10-30T09:00"), null);
        ReservationStat n3 = new ReservationStat(3, 3, LocalDateTime.parse("2026-11-05T10:00"), "NO_SHOW", 7, LocalDateTime.parse("2026-10-30T09:00"), null);
        when(reservations.findStatsInPeriod(SHOP, from.atStartOfDay(), TO.plusDays(1).atStartOfDay())).thenReturn(List.of(n1, n2, n3));
        when(reservations.findStatsByVehicleIds(eq(SHOP), any())).thenReturn(List.of(n1, n2, n3));
        when(maintenance.findVisitDates(eq(SHOP), any())).thenReturn(Map.of());
        when(customers.findVehicleCustomerIds(SHOP)).thenReturn(Map.of(1L, 10L, 2L, 20L, 3L, 30L));
        // 고객 20: 마지막 연락이 연락 거부(노쇼 전) → 연락 대상 아님
        when(contacts.findContactsInPeriod(eq(SHOP), any(), any())).thenReturn(List.of(new ContactRef(20, "REFUSED", LocalDateTime.parse("2026-10-01T10:00"))));
        // 차량 3은 익명화 고객(활성 목록에 없음)
        when(customers.findWorkableVehicleSummaries(eq(SHOP), any())).thenReturn(Map.of(1L, new VehicleSummary(1, "11가0001", 10, "고객10", "010", true),
            2L, new VehicleSummary(2, "22나0002", 20, "고객20", "010", true)));

        ReportResponse report = service.report(SHOP, from, TO);

        assertThat(report.noShows().notRecovered().items()).extracting(ReportResponse.NoShowItem::vehicleId).containsExactly(1L);
        assertThat(report.noShows().notRecovered().count()).isEqualTo(1);
    }
}
