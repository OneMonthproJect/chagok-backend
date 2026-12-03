package com.wanted.chagok.screen.stats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.wanted.chagok.domain.account.api.AssigneeRef;
import com.wanted.chagok.domain.account.api.StaffReader;
import com.wanted.chagok.global.auth.StaffRole;
import com.wanted.chagok.domain.contact.api.ContactReader;
import com.wanted.chagok.domain.contact.api.ContactRef;
import com.wanted.chagok.domain.customer.api.CustomerReader;
import com.wanted.chagok.domain.customer.api.VehicleSummary;
import com.wanted.chagok.domain.item.api.ItemReader;
import com.wanted.chagok.domain.item.api.ItemRef;
import com.wanted.chagok.domain.maintenance.api.MaintenanceReader;
import com.wanted.chagok.domain.maintenance.api.RecordCount;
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
    private ReportService service;

    @BeforeEach
    void setUp() {
        service = new ReportService(reservations, contacts, customers, maintenance, items, staff,
            new CustomerStatsService(customers, maintenance), clock);
        when(customers.findVehicleCustomerIds(SHOP)).thenReturn(Map.of());
        when(contacts.findContactsInPeriod(anyLong(), any(), any())).thenReturn(List.of());
        when(maintenance.countRecordsByItemAndType(anyLong(), any(), any())).thenReturn(List.of());
        when(reservations.findStatsInPeriod(anyLong(), any(), any())).thenReturn(List.of());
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
    @DisplayName("데이터가 없으면 건수 0, 비율은 모두 null(0%가 아님), 표본 부족이라 경향 제안 없음")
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
        assertThat(report.contacts().conversionRate()).isNull();
        assertThat(report.contacts().byResult()).hasSize(6);
        assertThat(report.sampleSufficient()).isFalse();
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
    @DisplayName("기간 검사: from > to 400(from), 92일 넘으면 400(from), 생략하면 오늘까지 30일")
    void periodValidation() {
        assertThatThrownBy(() -> service.report(SHOP, TO, FROM))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.fieldErrors()).extracting(f -> f.field()).containsExactly("from"));
        assertThatThrownBy(() -> service.report(SHOP, TO.minusDays(92), TO))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_INPUT));
        assertThat(service.report(SHOP, TO.minusDays(91), TO).period().days()).isEqualTo(92);
        assertThat(service.report(SHOP, null, null).period()).isEqualTo(new ReportResponse.Period(LocalDate.of(2026, 11, 1), TO, 30));
    }

    @Test
    @DisplayName("기간 검사 극단값(PM 리뷰): int로 감기면 30일로 보일 만큼 먼 from·DB 범위 밖 to → 400, 범위 안의 아주 긴 기간도 92일 검사로 400")
    void periodValidationExtremes() {
        // 일수 84 × 2^32 + 29 — int로 자르면 30일로 보이던 값
        LocalDate farPast = TO.minusDays(84L * (1L << 32) + 28);
        assertThatThrownBy(() -> service.report(SHOP, farPast, TO))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.fieldErrors()).extracting(f -> f.field()).containsExactly("from"));
        assertThatThrownBy(() -> service.report(SHOP, TO, LocalDate.of(10000, 1, 1)))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.fieldErrors()).extracting(f -> f.field()).containsExactly("to"));
        // 범위 안(1000-01-01 ~ 9999-12-30)의 가장 긴 기간은 범위 검사를 지나 92일 검사(from)로 400 — 9999-12-31은 범위 검사(to)가 먼저 막는다
        assertThatThrownBy(() -> service.report(SHOP, LocalDate.of(1000, 1, 1), LocalDate.of(9999, 12, 30)))
            .isInstanceOfSatisfying(BusinessException.class, e -> {
                assertThat(e.code()).isEqualTo(ErrorCode.INVALID_INPUT);
                assertThat(e.fieldErrors()).extracting(f -> f.field()).containsExactly("from");
                assertThat(e.fieldErrors().get(0).reason()).contains("92");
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
    @DisplayName("연락 후 예약: 연락 뒤 14일 안 그 고객 차량 예약이 새로 생긴 고객 / 연락한 고객(같은 고객 여러 연락은 1명), R3 제안")
    void contactConversion() {
        LocalDateTime contacted = LocalDateTime.parse("2026-11-24T09:00");
        when(contacts.findContactsInPeriod(SHOP, FROM.atStartOfDay(), TO.plusDays(1).atStartOfDay())).thenReturn(List.of(
            new ContactRef(10, "ABSENT", contacted),
            new ContactRef(10, "RESERVED", contacted.plusHours(2)),
            new ContactRef(20, "CONTACTED", contacted),
            new ContactRef(30, "ABSENT", contacted)));
        when(customers.findVehicleCustomerIds(SHOP)).thenReturn(Map.of(1L, 10L, 2L, 20L, 3L, 30L));
        when(maintenance.findVisitDates(eq(SHOP), any())).thenReturn(Map.of());
        when(reservations.findStatsByVehicleIds(eq(SHOP), any())).thenReturn(List.of(
            new ReservationStat(1, 1, contacted.plusDays(7), "RESERVED", 1, contacted.plusHours(3)),   // 고객 10: 연락 뒤 등록 → 전환
            new ReservationStat(2, 2, contacted.plusDays(30), "RESERVED", 1, contacted.plusDays(15)),  // 고객 20: 15일 뒤 등록 → 아님
            new ReservationStat(3, 3, contacted.plusDays(3), "RESERVED", 1, contacted.minusDays(1)))); // 고객 30: 연락 전 등록 → 아님
        // R3는 활성 고객만 — 고객 30은 비활성(활성 차량 요약에 없음)
        when(customers.findWorkableVehicleSummaries(eq(SHOP), any())).thenReturn(Map.of(
            1L, new VehicleSummary(1, "11가0001", 10, "고객10", "010", true), 2L, new VehicleSummary(2, "22나0002", 20, "고객20", "010", true)));

        ReportResponse report = service.report(SHOP, FROM, TO);

        assertThat(report.contacts().total()).isEqualTo(4);
        assertThat(report.contacts().byResult()).containsEntry("ABSENT", 2L).containsEntry("RESERVED", 1L);
        assertThat(report.contacts().contactedCustomers()).isEqualTo(3);
        assertThat(report.contacts().convertedCustomers()).isEqualTo(1);
        assertThat(report.contacts().conversionRate()).isEqualTo(0.3333);
        assertThat(report.contacts().byResultRate()).containsEntry("ABSENT", 0.5).containsEntry("RESERVED", 0.25);
        assertThat(report.contacts().activeNotConvertedCustomers()).isEqualTo(1); // 고객 20만(30은 비활성)
        assertThat(report.suggestions()).singleElement().satisfies(s -> {
            assertThat(s.id()).isEqualTo("R3");
            assertThat(s.message()).isEqualTo("연락했지만 아직 예약이 확인되지 않은 고객 1명이 있습니다.");
        });
    }

    @Test
    @DisplayName("연락 후 예약 14일 경계: 연락 시각 + 14일 정각 등록은 전환, + 14일 1분은 아님")
    void contactConversionBoundary() {
        LocalDateTime contacted = LocalDateTime.parse("2026-11-24T09:00");
        when(contacts.findContactsInPeriod(SHOP, FROM.atStartOfDay(), TO.plusDays(1).atStartOfDay())).thenReturn(List.of(
            new ContactRef(10, "ABSENT", contacted), new ContactRef(20, "ABSENT", contacted)));
        when(customers.findVehicleCustomerIds(SHOP)).thenReturn(Map.of(1L, 10L, 2L, 20L));
        when(maintenance.findVisitDates(eq(SHOP), any())).thenReturn(Map.of());
        when(customers.findWorkableVehicleSummaries(eq(SHOP), any())).thenReturn(Map.of());
        when(reservations.findStatsByVehicleIds(eq(SHOP), any())).thenReturn(List.of(
            new ReservationStat(1, 1, contacted.plusDays(20), "RESERVED", 1, contacted.plusDays(14)),
            new ReservationStat(2, 2, contacted.plusDays(20), "RESERVED", 1, contacted.plusDays(14).plusMinutes(1))));

        assertThat(service.report(SHOP, FROM, TO).contacts().convertedCustomers()).isEqualTo(1);
    }

    @Test
    @DisplayName("표본 10건 이상: 요일 평균 최댓값 ≥ 최솟값×2면 R4, 활성 담당 2명 이상에 한 사람 60% 이상이면 R5 — 9건이면 둘 다 없음")
    void trendSuggestionsNeedSample() {
        List<ReservationStat> ten = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            ten.add(r(i + 1, i + 1, "2026-11-24T10:00", "COMPLETED", 1)); // 월요일 8건, 담당 1
        }
        ten.add(r(9, 9, "2026-11-25T10:00", "COMPLETED", 2));  // 화 1건
        ten.add(r(10, 10, "2026-11-26T10:00", "COMPLETED", 2)); // 수 1건
        period(ten, List.of());
        when(staff.findNames(eq(SHOP), any())).thenReturn(Map.of(1L, "박사장", 2L, "김정비"));
        when(staff.findAssignees(SHOP)).thenReturn(List.of(new AssigneeRef(1, "박사장", StaffRole.OWNER, 0),
            new AssigneeRef(2, "김정비", StaffRole.MECHANIC, 1)));

        ReportResponse report = service.report(SHOP, FROM, TO);
        assertThat(report.sampleSufficient()).isTrue();
        assertThat(report.suggestions()).extracting(ReportResponse.Suggestion::id).containsExactly("R4", "R5");
        assertThat(report.byAssignee()).extracting(ReportResponse.AssigneeCount::reservations).containsExactly(8L, 2L);

        period(ten.subList(0, 9), List.of());
        assertThat(service.report(SHOP, FROM, TO).suggestions()).isEmpty();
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
}
