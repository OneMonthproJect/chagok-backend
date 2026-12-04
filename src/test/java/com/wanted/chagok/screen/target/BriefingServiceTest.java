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
import com.wanted.chagok.domain.reservation.api.ReservationDay;
import com.wanted.chagok.domain.reservation.api.ReservationReader;
import com.wanted.chagok.domain.reservation.api.ReservationRef;
import com.wanted.chagok.domain.reservation.api.ReservationStat;
import com.wanted.chagok.global.config.ClockConfig;
import com.wanted.chagok.screen.target.dto.BriefingResponse;
import com.wanted.chagok.screen.target.dto.TargetListResponse;
import com.wanted.chagok.screen.target.service.BriefingService;
import com.wanted.chagok.screen.target.service.TargetService;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * API 57 오늘 운영 브리핑 (P1-보완 04, 계약 chagok-docs#317 issuecomment-7344348004). 14 판정(TargetService)과 도메인 api는 가짜.
 * 오늘 = 2026-11-30(월) 15:00 서울.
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
    private BriefingService service;

    @BeforeEach
    void setUp() {
        service = new BriefingService(targets, reservations, contacts, customers, maintenance, clock);
        when(targets.getTargets(SHOP)).thenReturn(new TargetListResponse(TODAY, List.of()));
        when(reservations.findNeedsAction(SHOP)).thenReturn(List.of());
        when(reservations.findStatsInPeriod(anyLong(), any(), any())).thenReturn(List.of());
        when(reservations.findByDate(SHOP, TODAY)).thenReturn(new ReservationDay(0, List.of()));
        when(contacts.findContactsInPeriod(anyLong(), any(), any())).thenReturn(List.of());
        when(customers.findVehicleSummaries(eq(SHOP), any())).thenReturn(Map.of());
        when(customers.findWorkableVehicleSummaries(eq(SHOP), any())).thenReturn(Map.of());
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
    @DisplayName("업무 6종이 우선순위 순으로 0건이어도 있고, 공백은 내일부터 7일·모두 0이면 7일 모두 가장 적은 날, 도래 없으면 안내 없음")
    void emptyHasAllKindsInOrder() {
        BriefingResponse briefing = service.getBriefing(SHOP);

        assertThat(briefing.date()).isEqualTo(TODAY);
        assertThat(briefing.tasks()).extracting(BriefingResponse.Task::key).containsExactly("PAST_DUE_RESERVATION",
            "DUE_NOT_CONTACTED", "SOON_NOT_CONTACTED", "CONTACTED_NO_RESERVATION", "CANCELED_NOT_REBOOKED", "TODAY_RESERVATIONS");
        assertThat(briefing.tasks()).allSatisfy(t -> assertThat(t.count()).isZero());
        assertThat(briefing.distinctCustomerCount()).isZero();
        assertThat(briefing.slots().days()).hasSize(7).first().isEqualTo(new BriefingResponse.Day(TODAY.plusDays(1), 0));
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
        when(reservations.findStatsInPeriod(SHOP, TODAY.minusDays(29).atStartOfDay(), TODAY.plusDays(1).atStartOfDay()))
            .thenReturn(List.of(canceled, canceledInactive));
        when(maintenance.findVisitDates(eq(SHOP), any())).thenReturn(Map.of());
        // 판정은 reservation.api 한 곳(CanceledFollowUpTest) — 여기서는 그 결과에서 활성 차량만 남기는지 본다
        when(reservations.findCanceledNotRebooked(eq(SHOP), any(), any())).thenReturn(new java.util.LinkedHashMap<>(Map.of(1L, canceled, 2L, canceledInactive)));
        when(customers.findWorkableVehicleSummaries(eq(SHOP), any())).thenReturn(Map.of(1L, summary(1, 10)));
        ReservationStat overdue = new ReservationStat(9, 9, TODAY.minusDays(1).atTime(10, 0), "RESERVED", 1, TODAY.minusDays(5).atStartOfDay());
        // 같은 차량의 처리 필요 예약 2건 — 대상 수는 차량 수(1)가 아니라 예약 건수(2) (PM 확정 ②)
        ReservationStat overdueSameVehicle = new ReservationStat(10, 9, TODAY.minusDays(2).atTime(10, 0), "RESERVED", 1, TODAY.minusDays(6).atStartOfDay());
        when(reservations.findNeedsAction(SHOP)).thenReturn(List.of(overdue, overdueSameVehicle));
        when(customers.findVehicleSummaries(eq(SHOP), any())).thenReturn(Map.of(9L, summary(9, 90)));
        when(reservations.findByDate(SHOP, TODAY)).thenReturn(new ReservationDay(3, List.of()));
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
}
