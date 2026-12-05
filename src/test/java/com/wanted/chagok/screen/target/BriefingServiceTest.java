package com.wanted.chagok.screen.target;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.wanted.chagok.domain.contact.api.ContactReader;
import com.wanted.chagok.domain.contact.api.ContactRef;
import com.wanted.chagok.domain.customer.api.CustomerReader;
import com.wanted.chagok.domain.customer.api.VehicleSummary;
import com.wanted.chagok.domain.cycle.api.ItemStatus;
import com.wanted.chagok.domain.maintenance.api.MaintenanceReader;
import com.wanted.chagok.domain.part.api.PartStockReader;
import com.wanted.chagok.domain.reservation.api.ReservationReader;
import com.wanted.chagok.domain.reservation.api.ReservationRef;
import com.wanted.chagok.domain.reservation.api.ReservationStat;
import com.wanted.chagok.domain.shop.api.BusinessCalendar;
import com.wanted.chagok.domain.shop.api.ShopReader;
import com.wanted.chagok.global.config.ClockConfig;
import com.wanted.chagok.screen.target.dto.BriefingResponse;
import com.wanted.chagok.screen.target.dto.TargetListResponse;
import com.wanted.chagok.screen.target.service.BriefingService;
import com.wanted.chagok.screen.target.service.TargetService;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * API 57 오늘 운영 브리핑 (P1-보완 04, 계약 chagok-docs#317 issuecomment-7344348004). 14 판정(TargetService)과 도메인 api는 가짜.
 * 오늘 = 2026-11-30(월) 15:00 서울. P2-E2 확장(chagok-docs#335 issuecomment-7406155741): today·노쇼 후 미예약·topTask·inventory·7일 휴무.
 */
class BriefingServiceTest {

    private static final long SHOP = 1L;
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 30);
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-30T06:00:00Z"), ClockConfig.SEOUL);

    private final TargetService targets = mock(TargetService.class);
    private final ReservationReader reservations = mock(ReservationReader.class);
    private final ContactReader contacts = mock(ContactReader.class);
    private final CustomerReader customers = mock(CustomerReader.class);
    private final MaintenanceReader maintenance = mock(MaintenanceReader.class);
    private final PartStockReader parts = mock(PartStockReader.class);
    private final ShopReader shops = mock(ShopReader.class);
    private BriefingService service;

    private static final LocalDateTime RECENT_FROM = TODAY.minusDays(29).atStartOfDay();
    private static final LocalDateTime TOMORROW = TODAY.plusDays(1).atStartOfDay();

    @BeforeEach
    void setUp() {
        service = new BriefingService(targets, reservations, contacts, customers, maintenance, parts, shops, clock);
        when(targets.getTargets(SHOP)).thenReturn(new TargetListResponse(TODAY, List.of()));
        when(reservations.findNeedsAction(SHOP)).thenReturn(List.of());
        when(reservations.findStatsInPeriod(anyLong(), any(), any())).thenReturn(List.of());
        when(contacts.findContactsInPeriod(anyLong(), any(), any())).thenReturn(List.of());
        when(customers.findVehicleSummaries(eq(SHOP), any())).thenReturn(Map.of());
        when(customers.findWorkableVehicleSummaries(eq(SHOP), any())).thenReturn(Map.of());
        when(parts.summarize(SHOP)).thenReturn(new PartStockReader.StockSummary(0, 0, 0));
        when(shops.findCalendar(SHOP)).thenReturn(java.util.Optional.empty());
    }

    private static TargetListResponse.Item target(long customerId, long vehicleId, ItemStatus status, boolean reserved, LocalDate contactedAt) {
        return new TargetListResponse.Item(customerId, "고객" + customerId, "010-****-0000", vehicleId, "12가000" + vehicleId,
            List.of(new TargetListResponse.TargetItem(1L, "엔진오일", status, TODAY.minusDays(3), TODAY.minusMonths(6), null, null)),
            reserved ? new TargetListResponse.ActiveReservation(100 + vehicleId, TODAY.plusDays(2).atTime(10, 0)) : null, contactedAt);
    }

    private static VehicleSummary summary(long vehicleId, long customerId) {
        return new VehicleSummary(vehicleId, "12가000" + vehicleId, customerId, "고객" + customerId, "010-0000-0000", true);
    }

    private static Map<String, BriefingResponse.Task> byKey(BriefingResponse briefing) {
        return briefing.tasks().stream().collect(Collectors.toMap(BriefingResponse.Task::key, t -> t));
    }

    @Test
    @DisplayName("업무 7종이 우선순위 순으로 0건이어도 있고(노쇼 후 미예약은 취소 후 미재예약 다음·오늘 예약 앞), today 5개 상태 0·연락 0, topTask null, "
        + "재고 0·0·0, 공백은 내일부터 7일·운영시간 미설정이면 휴무 없음·7일 모두 가장 적은 날, 도래 없으면 안내 없음")
    void emptyHasAllKindsInOrder() {
        BriefingResponse briefing = service.getBriefing(SHOP);

        assertThat(briefing.date()).isEqualTo(TODAY);
        assertThat(briefing.tasks()).extracting(BriefingResponse.Task::key).containsExactly("PAST_DUE_RESERVATION",
            "DUE_NOT_CONTACTED", "SOON_NOT_CONTACTED", "CONTACTED_NO_RESERVATION", "CANCELED_NOT_REBOOKED", "NO_SHOW_NOT_FOLLOWED",
            "TODAY_RESERVATIONS");
        assertThat(briefing.tasks()).allSatisfy(t -> assertThat(t.count()).isZero());
        assertThat(briefing.today().byStatus()).containsExactly(Map.entry("RESERVED", 0), Map.entry("IN_PROGRESS", 0),
            Map.entry("COMPLETED", 0), Map.entry("CANCELED", 0), Map.entry("NO_SHOW", 0));
        assertThat(briefing.today().contacts()).isZero();
        assertThat(briefing.topTask()).isNull();
        assertThat(briefing.inventory()).isEqualTo(new BriefingResponse.Inventory(0, 0, 0));
        assertThat(briefing.distinctCustomerCount()).isZero();
        assertThat(briefing.slots().days()).hasSize(7).first().isEqualTo(new BriefingResponse.Day(TODAY.plusDays(1), 0, false));
        assertThat(briefing.slots().days()).noneMatch(BriefingResponse.Day::closed);
        assertThat(briefing.slots().lowest()).hasSize(7);
        assertThat(briefing.slots().hint()).isNull();
    }

    @Test
    @DisplayName("미연락: 14 대상 중 예약 없음 + 연락 기록 없음만 — 도래 포함 차량은 DUE, 임박만은 SOON, 건수=차량·대상=고객")
    void notContactedUsesTargets() {
        when(targets.getTargets(SHOP)).thenReturn(new TargetListResponse(TODAY, List.of(
            target(10, 11, ItemStatus.DUE, false, null),
            target(10, 12, ItemStatus.DUE, false, null),          // 같은 고객 두 대 → 고객 1명
            target(20, 21, ItemStatus.DUE, true, null),           // 예약 있음 → 빠짐
            target(30, 31, ItemStatus.DUE, false, TODAY.minusDays(3)), // 최근 연락 → 빠짐
            target(40, 41, ItemStatus.SOON, false, null))));

        BriefingResponse briefing = service.getBriefing(SHOP);
        Map<String, BriefingResponse.Task> tasks = byKey(briefing);

        assertThat(tasks.get("DUE_NOT_CONTACTED").count()).isEqualTo(2);
        assertThat(tasks.get("DUE_NOT_CONTACTED").targetCount()).isEqualTo(1);
        assertThat(tasks.get("DUE_NOT_CONTACTED").items()).extracting(BriefingResponse.TaskItem::date).containsOnly(TODAY.minusDays(3));
        assertThat(tasks.get("SOON_NOT_CONTACTED").count()).isEqualTo(1);
        assertThat(briefing.distinctCustomerCount()).isEqualTo(2);
        assertThat(briefing.slots().hint()).isNotNull(); // 도래 미연락이 있으면 공백 안내
    }

    @Test
    @DisplayName("연락 후 미예약: contact 후보(마지막 부재·연락함) → reservation 예약 확인 → 활성 고객만, 연락 시각 늦은 순 그대로")
    void contactedNoReservation() {
        LocalDateTime at = TODAY.minusDays(5).atTime(10, 0);
        // 판정은 contact(ContactServiceTest)·reservation(ReservationServiceTest) 한 곳 — 여기서는 조립을 본다
        when(contacts.findRecentNoReservationCandidates(SHOP)).thenReturn(List.of(
            new ContactRef(30, "CONTACTED", at.plusHours(1)), // 그 뒤 예약 → 빠짐
            new ContactRef(10, "ABSENT", at),
            new ContactRef(50, "CONTACTED", at)));            // 비활성 고객 → 빠짐
        when(customers.findVehicleCustomerIds(SHOP)).thenReturn(Map.of(1L, 10L, 3L, 30L, 5L, 50L, 9L, 90L));
        when(customers.findWorkableVehicleSummaries(eq(SHOP), any())).thenReturn(Map.of(1L, summary(1, 10), 3L, summary(3, 30)));
        when(reservations.findKeysBookedSince(eq(SHOP), any(), any())).thenReturn(Set.of(30L));

        BriefingResponse.Task task = byKey(service.getBriefing(SHOP)).get("CONTACTED_NO_RESERVATION");

        assertThat(task.count()).isEqualTo(1);
        assertThat(task.items()).singleElement().satisfies(item -> {
            assertThat(item.customerId()).isEqualTo(10);
            assertThat(item.vehicleId()).isEqualTo(1L);
            assertThat(item.date()).isEqualTo(TODAY.minusDays(5));
        });
    }

    @Test
    @DisplayName("취소 후 미재예약: 최근 30일 예약 시각의 취소 차량 중 그 뒤 예약·방문 없는 활성 차량, 처리 필요·오늘 예약은 reservation 값 그대로")
    void canceledAndPastDue() {
        ReservationStat canceled = new ReservationStat(1, 1, TODAY.minusDays(3).atTime(10, 0), "CANCELED", 1, TODAY.minusDays(10).atStartOfDay());
        ReservationStat canceledInactive = new ReservationStat(2, 2, TODAY.minusDays(2).atTime(10, 0), "CANCELED", 1, TODAY.minusDays(10).atStartOfDay());
        // 오늘 예약: 예약 2·진행 1·취소 1 → 오늘 예약 건수 3(취소 제외, today.byStatus와 같은 재료)
        List<ReservationStat> todays = List.of(
            new ReservationStat(30, 30, TODAY.atTime(9, 0), "RESERVED", 1, TODAY.minusDays(2).atStartOfDay()),
            new ReservationStat(31, 31, TODAY.atTime(10, 0), "RESERVED", 1, TODAY.minusDays(2).atStartOfDay()),
            new ReservationStat(32, 32, TODAY.atTime(11, 0), "IN_PROGRESS", 1, TODAY.minusDays(2).atStartOfDay()),
            new ReservationStat(33, 33, TODAY.atTime(12, 0), "CANCELED", 1, TODAY.minusDays(2).atStartOfDay()));
        List<ReservationStat> recent = new java.util.ArrayList<>(List.of(canceled, canceledInactive));
        recent.addAll(todays);
        when(reservations.findStatsInPeriod(SHOP, RECENT_FROM, TOMORROW)).thenReturn(recent);
        when(maintenance.findVisitDates(eq(SHOP), any())).thenReturn(Map.of());
        // 판정은 reservation.api 한 곳(CanceledFollowUpTest) — 여기서는 그 결과에서 활성 차량만 남기는지 본다
        when(reservations.findCanceledNotRebooked(eq(SHOP), any(), any())).thenReturn(new java.util.LinkedHashMap<>(Map.of(1L, canceled, 2L, canceledInactive)));
        when(customers.findWorkableVehicleSummaries(eq(SHOP), any())).thenReturn(Map.of(1L, summary(1, 10)));
        ReservationStat overdue = new ReservationStat(9, 9, TODAY.minusDays(1).atTime(10, 0), "RESERVED", 1, TODAY.minusDays(5).atStartOfDay());
        // 같은 차량의 처리 필요 예약 2건 — 대상 수는 차량 수(1)가 아니라 예약 건수(2) (PM 확정 ②)
        ReservationStat overdueSameVehicle = new ReservationStat(10, 9, TODAY.minusDays(2).atTime(10, 0), "RESERVED", 1, TODAY.minusDays(6).atStartOfDay());
        when(reservations.findNeedsAction(SHOP)).thenReturn(List.of(overdue, overdueSameVehicle));
        when(customers.findVehicleSummaries(eq(SHOP), any())).thenReturn(Map.of(9L, summary(9, 90)));
        when(reservations.findStatsInPeriod(SHOP, TODAY.plusDays(1).atStartOfDay(), TODAY.plusDays(8).atStartOfDay())).thenReturn(List.of(
            new ReservationStat(20, 20, TODAY.plusDays(1).atTime(10, 0), "RESERVED", 1, TODAY.atStartOfDay()),
            new ReservationStat(21, 21, TODAY.plusDays(2).atTime(10, 0), "CANCELED", 1, TODAY.atStartOfDay())));

        BriefingResponse briefing = service.getBriefing(SHOP);
        Map<String, BriefingResponse.Task> tasks = byKey(briefing);

        assertThat(tasks.get("CANCELED_NOT_REBOOKED").count()).isEqualTo(1);
        assertThat(tasks.get("CANCELED_NOT_REBOOKED").items()).extracting(BriefingResponse.TaskItem::vehicleId).containsExactly(1L);
        assertThat(tasks.get("PAST_DUE_RESERVATION").items()).extracting(BriefingResponse.TaskItem::reservationId).containsExactly(9L, 10L);
        assertThat(tasks.get("PAST_DUE_RESERVATION").count()).isEqualTo(2);
        assertThat(tasks.get("PAST_DUE_RESERVATION").targetCount()).isEqualTo(2);
        assertThat(tasks.get("TODAY_RESERVATIONS").count()).isEqualTo(3);
        assertThat(tasks.get("TODAY_RESERVATIONS").targetCount()).isZero(); // 건수만, 대상 목록 없음
        assertThat(tasks.get("TODAY_RESERVATIONS").items()).isEmpty();
        assertThat(briefing.today().byStatus()).containsEntry("RESERVED", 2).containsEntry("IN_PROGRESS", 1)
            .containsEntry("CANCELED", 1).containsEntry("COMPLETED", 0).containsEntry("NO_SHOW", 0);
        assertThat(briefing.topTask()).isEqualTo("PAST_DUE_RESERVATION"); // 순서상 첫 업무
        assertThat(briefing.distinctCustomerCount()).isEqualTo(1); // 처리 필요 예약은 고객 합집합에 넣지 않는다
        assertThat(briefing.slots().days().get(0).count()).isEqualTo(1);
        assertThat(briefing.slots().days().get(1).count()).isZero(); // 취소는 세지 않는다
        assertThat(briefing.slots().lowest()).doesNotContain(TODAY.plusDays(1));
    }

    @Test
    @DisplayName("57 미연락 업무의 date는 그 차량 대상 항목 중 가장 이른 다음 정비일이고 null이 아니다(08 8.9) — 다음 정비일이 없는 대상은 전제 위반으로 실패")
    void notContactedDateIsEarliestAndNeverNull() {
        TargetListResponse.Item twoItems = new TargetListResponse.Item(7L, "고객7", "010-****-0000", 70L, "12가0070",
            List.of(new TargetListResponse.TargetItem(1L, "엔진오일", ItemStatus.SOON, TODAY.plusDays(20), TODAY.minusMonths(5), null, null),
                new TargetListResponse.TargetItem(2L, "타이어", ItemStatus.DUE, TODAY.minusDays(4), TODAY.minusMonths(12), null, null)),
            null, null);
        when(targets.getTargets(SHOP)).thenReturn(new TargetListResponse(TODAY, List.of(twoItems)));
        assertThat(byKey(service.getBriefing(SHOP)).get("DUE_NOT_CONTACTED").items())
            .extracting(BriefingResponse.TaskItem::date).containsExactly(TODAY.minusDays(4));

        TargetListResponse.Item noDate = new TargetListResponse.Item(8L, "고객8", "010-****-0000", 80L, "12가0080",
            List.of(new TargetListResponse.TargetItem(1L, "엔진오일", ItemStatus.DUE, null, null, null, null)), null, null);
        when(targets.getTargets(SHOP)).thenReturn(new TargetListResponse(TODAY, List.of(noDate)));
        assertThatThrownBy(() -> service.getBriefing(SHOP))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("vehicleId=80");
    }

    @Test
    @DisplayName("노쇼 후 미예약: reservation 판정(재예약·방문 제외) 결과에서 활성 차량만, 기준 노쇼 시각 이후 그 고객 연락이 있으면 뺀다(같은 시각 포함) "
        + "— 차량 단위·고객 합집합에 들어가고 topTask가 된다")
    void noShowNotFollowed() {
        ReservationStat noShowA = new ReservationStat(1, 1, TODAY.minusDays(2).atTime(10, 0), "NO_SHOW", 1, TODAY.minusDays(9).atStartOfDay());
        ReservationStat noShowContacted = new ReservationStat(2, 2, TODAY.minusDays(5).atTime(10, 0), "NO_SHOW", 1, TODAY.minusDays(9).atStartOfDay());
        ReservationStat noShowContactedBefore = new ReservationStat(3, 3, TODAY.minusDays(3).atTime(10, 0), "NO_SHOW", 1, TODAY.minusDays(9).atStartOfDay());
        ReservationStat noShowInactive = new ReservationStat(4, 4, TODAY.minusDays(4).atTime(10, 0), "NO_SHOW", 1, TODAY.minusDays(9).atStartOfDay());
        List<ReservationStat> noShows = List.of(noShowA, noShowContacted, noShowContactedBefore, noShowInactive);
        when(reservations.findStatsInPeriod(SHOP, RECENT_FROM, TOMORROW)).thenReturn(noShows);
        when(maintenance.findVisitDates(eq(SHOP), any())).thenReturn(Map.of());
        Map<Long, ReservationStat> notRebooked = new LinkedHashMap<>();
        notRebooked.put(1L, noShowA);
        notRebooked.put(3L, noShowContactedBefore);
        notRebooked.put(4L, noShowInactive);
        notRebooked.put(2L, noShowContacted);
        when(reservations.findNoShowNotRebooked(SHOP, noShows, Map.of())).thenReturn(notRebooked);
        when(customers.findWorkableVehicleSummaries(eq(SHOP), any()))
            .thenReturn(Map.of(1L, summary(1, 10), 2L, summary(2, 20), 3L, summary(3, 30)));
        when(contacts.findContactsInPeriod(SHOP, RECENT_FROM, TOMORROW)).thenReturn(List.of(
            new ContactRef(20, "ABSENT", TODAY.minusDays(5).atTime(10, 0)),   // 노쇼 시각과 같음 → 연락됨, 빠짐
            new ContactRef(30, "ABSENT", TODAY.minusDays(3).atTime(9, 59)),   // 노쇼 전 연락 → 남음
            new ContactRef(99, "CONTACTED", TODAY.atTime(9, 0))));            // 다른 고객의 오늘 연락 → today.contacts 1

        BriefingResponse briefing = service.getBriefing(SHOP);
        BriefingResponse.Task task = byKey(briefing).get("NO_SHOW_NOT_FOLLOWED");

        assertThat(task.unit()).isEqualTo("VEHICLE");
        assertThat(task.count()).isEqualTo(2);
        assertThat(task.targetCount()).isEqualTo(2);
        assertThat(task.items()).extracting(BriefingResponse.TaskItem::vehicleId).containsExactly(1L, 3L); // 판정 결과 순서(시각 늦은 순)
        assertThat(task.items()).allSatisfy(i -> assertThat(i.reservationId()).isNull());
        assertThat(task.items().get(0).date()).isEqualTo(TODAY.minusDays(2));
        assertThat(briefing.distinctCustomerCount()).isEqualTo(2);
        assertThat(briefing.topTask()).isEqualTo("NO_SHOW_NOT_FOLLOWED");
        assertThat(briefing.today().contacts()).isEqualTo(1);
        assertThat(byKey(briefing).get("TODAY_RESERVATIONS").count()).isZero(); // 노쇼는 지난 날짜라 오늘 예약이 아니다
    }

    @Test
    @DisplayName("topTask: 오늘 예약만 있으면 null, 여러 업무가 있으면 순서상 앞선 것")
    void topTaskSkipsTodayAndFollowsOrder() {
        when(reservations.findStatsInPeriod(SHOP, RECENT_FROM, TOMORROW)).thenReturn(List.of(
            new ReservationStat(1, 1, TODAY.atTime(16, 0), "RESERVED", 1, TODAY.minusDays(1).atStartOfDay())));
        BriefingResponse onlyToday = service.getBriefing(SHOP);
        assertThat(byKey(onlyToday).get("TODAY_RESERVATIONS").count()).isEqualTo(1);
        assertThat(onlyToday.topTask()).isNull();

        when(targets.getTargets(SHOP)).thenReturn(new TargetListResponse(TODAY, List.of(
            target(40, 41, ItemStatus.SOON, false, null), target(10, 11, ItemStatus.DUE, false, null))));
        assertThat(service.getBriefing(SHOP).topTask()).isEqualTo("DUE_NOT_CONTACTED");
    }

    @Test
    @DisplayName("inventory: part.api 요약을 그대로 싣는다(판정은 75와 같은 한 곳)")
    void inventoryFromPartApi() {
        when(parts.summarize(SHOP)).thenReturn(new PartStockReader.StockSummary(12, 1, 2));
        assertThat(service.getBriefing(SHOP).inventory()).isEqualTo(new BriefingResponse.Inventory(12, 1, 2));
    }

    @Test
    @DisplayName("7일 휴무: 정기 휴무 요일·임시 휴무 날짜는 closed이고 lowest에서 빠진다(쉬는 날 예약도 count에는 센다), 7일 모두 휴무면 lowest 빈 배열")
    void closedDaysExcludedFromLowest() {
        // 내일 = 12-01(화). 일요일 정기 휴무 → 12-06(일), 임시 휴무 12-02(수)
        Map<DayOfWeek, BusinessCalendar.Day> week = new EnumMap<>(DayOfWeek.class);
        for (DayOfWeek d : DayOfWeek.values()) {
            week.put(d, d == DayOfWeek.SUNDAY ? new BusinessCalendar.Day(true, null, null, null, null)
                : new BusinessCalendar.Day(false, LocalTime.of(9, 0), LocalTime.of(18, 0), null, null));
        }
        when(shops.findCalendar(SHOP)).thenReturn(java.util.Optional.of(new BusinessCalendar(week, Map.of(TODAY.plusDays(2), "공사"))));
        when(reservations.findStatsInPeriod(SHOP, TOMORROW, TODAY.plusDays(8).atStartOfDay())).thenReturn(List.of(
            new ReservationStat(1, 1, TODAY.plusDays(1).atTime(10, 0), "RESERVED", 1, TODAY.atStartOfDay()),
            new ReservationStat(2, 2, TODAY.plusDays(3).atTime(10, 0), "RESERVED", 1, TODAY.atStartOfDay()),
            new ReservationStat(3, 3, TODAY.plusDays(4).atTime(10, 0), "RESERVED", 1, TODAY.atStartOfDay()),
            new ReservationStat(4, 4, TODAY.plusDays(5).atTime(10, 0), "RESERVED", 1, TODAY.atStartOfDay()),
            new ReservationStat(5, 5, TODAY.plusDays(7).atTime(10, 0), "RESERVED", 1, TODAY.atStartOfDay())));

        BriefingResponse.Slots slots = service.getBriefing(SHOP).slots();

        assertThat(slots.days()).filteredOn(BriefingResponse.Day::closed).extracting(BriefingResponse.Day::date)
            .containsExactly(TODAY.plusDays(2), LocalDate.of(2026, 12, 6));
        // 휴무가 아닌 날은 모두 1건 → 휴무(0건) 이틀은 「적은 날」이 아니다
        assertThat(slots.lowest()).doesNotContain(TODAY.plusDays(2), LocalDate.of(2026, 12, 6)).hasSize(5);

        Map<DayOfWeek, BusinessCalendar.Day> allClosed = new EnumMap<>(DayOfWeek.class);
        for (DayOfWeek d : DayOfWeek.values()) {
            allClosed.put(d, new BusinessCalendar.Day(true, null, null, null, null));
        }
        when(shops.findCalendar(SHOP)).thenReturn(java.util.Optional.of(new BusinessCalendar(allClosed, Map.of())));
        BriefingResponse.Slots none = service.getBriefing(SHOP).slots();
        assertThat(none.days()).hasSize(7).allMatch(BriefingResponse.Day::closed);
        assertThat(none.lowest()).isEmpty();
        assertThat(none.days().get(0).count()).isEqualTo(1); // count는 그대로
    }
}
