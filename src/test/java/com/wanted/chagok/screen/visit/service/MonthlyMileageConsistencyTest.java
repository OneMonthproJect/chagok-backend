package com.wanted.chagok.screen.visit.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.wanted.chagok.domain.contact.api.ContactReader;
import com.wanted.chagok.domain.customer.api.CustomerReader;
import com.wanted.chagok.domain.customer.api.VehicleRef;
import com.wanted.chagok.domain.customer.api.VehicleSummary;
import com.wanted.chagok.domain.cycle.api.DueReason;
import com.wanted.chagok.domain.cycle.api.ItemStatus;
import com.wanted.chagok.domain.item.api.ItemReader;
import com.wanted.chagok.domain.item.api.ItemRef;
import com.wanted.chagok.domain.maintenance.api.MaintenanceReader;
import com.wanted.chagok.domain.maintenance.api.MaintenanceRecordRef;
import com.wanted.chagok.domain.reservation.api.ReservationAssignee;
import com.wanted.chagok.domain.reservation.api.ReservationDetail;
import com.wanted.chagok.domain.reservation.api.ReservationReader;
import com.wanted.chagok.global.config.ClockConfig;
import com.wanted.chagok.screen.booking.dto.PanelResponse;
import com.wanted.chagok.screen.booking.service.PanelService;
import com.wanted.chagok.screen.target.dto.TargetListResponse;
import com.wanted.chagok.screen.target.service.TargetService;
import com.wanted.chagok.screen.visit.dto.ItemStatusResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 월평균 주행거리(04 F-CYC-03, P1)가 같은 차량의 네 응답 — 항목 상태(10), 도래·임박 수(07), 재점검 대상(14), 예약 상세 패널(17) —
 * 에 똑같이 반영되는지 본다 (08: 17은 14와 같아야 하고 07은 10을 주행거리 없이 부른 결과와 같다, 05 POL-74). 계산은 cycle 한 곳이고 각
 * 화면은 값을 옮기기만 하므로, 같은 입력이면 같은 값이 나와야 한다. 각 도메인 {@code api}는 가짜(DB 없음).
 *
 * <p>오늘은 2026-11-24. 차량 하나, 엔진오일(6개월/10,000km)과 에어클리너(12개월/20,000km). 에어클리너를 2026-06-01 54,000km에,
 * 엔진오일을 2026-08-01 60,000km에 교체했다 — 서로 다른 항목의 기록이 한 차량의 월평균(61일에 6,000km)을 만든다(T21과 같은 방식).
 * 기간 기준으로는 엔진오일 2027-02-01, 에어클리너 2027-06-01이라 둘 다 여유지만, 월평균을 쓰면 엔진오일은 예상일 2026-11-10으로 도래,
 * 에어클리너는 예상일 2026-12-21로 임박이다.
 */
class MonthlyMileageConsistencyTest {

    private static final long SHOP = 3L;
    private static final long VEHICLE = 10L;
    private static final long CUSTOMER = 100L;
    private static final long RESERVATION = 4L;

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-24T06:00:00Z"), ClockConfig.SEOUL);

    private static final ItemRef OIL = new ItemRef(1L, "ENGINE_OIL", "엔진오일", 6, 10_000, true, 1);
    private static final ItemRef AIR = new ItemRef(2L, "AIR_CLEANER", "에어클리너", 12, 20_000, true, 2);

    // 61일(2026-06-01 → 2026-08-01)에 6,000km
    private static final LocalDate OIL_BASE = LocalDate.of(2026, 8, 1);
    private static final LocalDate AIR_BASE = LocalDate.of(2026, 6, 1);
    // ⌊10,000 × 61 ÷ 6,000⌋ = 101일, ⌊20,000 × 61 ÷ 6,000⌋ = 203일
    private static final LocalDate OIL_ESTIMATED = OIL_BASE.plusDays(101);
    private static final LocalDate AIR_ESTIMATED = AIR_BASE.plusDays(203);

    private final CustomerReader customerReader = mock(CustomerReader.class);
    private final ItemReader itemReader = mock(ItemReader.class);
    private final MaintenanceReader maintenanceReader = mock(MaintenanceReader.class);
    private final ReservationReader reservationReader = mock(ReservationReader.class);
    private final ContactReader contactReader = mock(ContactReader.class);

    private static MaintenanceRecordRef replace(long id, long itemId, LocalDate date, Integer mileage) {
        return new MaintenanceRecordRef(id, VEHICLE, itemId, date, mileage, "REPLACE", true, date.atStartOfDay(), null, null);
    }

    private void givenVehicleWithTwoItems(MaintenanceRecordRef... records) {
        when(itemReader.findActiveItems(SHOP)).thenReturn(List.of(OIL, AIR));
        when(maintenanceReader.findRecordsByVehicle(SHOP, List.of(VEHICLE))).thenReturn(Map.of(VEHICLE, List.of(records)));
        when(customerReader.getOwnedVehicle(SHOP, VEHICLE)).thenReturn(new VehicleRef(VEHICLE, CUSTOMER, "55차0010", "쏘나타", 2018, 97000));
        when(customerReader.findConsentedVehicles(SHOP))
            .thenReturn(List.of(new VehicleSummary(VEHICLE, "55차0010", CUSTOMER, "오세훈", "010-0000-0010", true)));
        when(customerReader.findVehicleSummaries(SHOP, List.of(VEHICLE)))
            .thenReturn(Map.of(VEHICLE, new VehicleSummary(VEHICLE, "55차0010", CUSTOMER, "오세훈", "010-0000-0010", true)));
        when(customerReader.getOwnedCustomer(SHOP, CUSTOMER)).thenReturn(new com.wanted.chagok.domain.customer.api.CustomerRef(
            CUSTOMER, "오세훈", "010-0000-0010", true, List.of(new VehicleRef(VEHICLE, CUSTOMER, "55차0010", "쏘나타", 2018, 97000)), 0));
        when(customerReader.maskPhone("010-0000-0010")).thenReturn("010-****-0010");
        when(reservationReader.getOwnedDetail(SHOP, RESERVATION)).thenReturn(new ReservationDetail(RESERVATION, VEHICLE,
            LocalDateTime.of(2026, 11, 25, 15, 0), "RESERVED", false, 0, List.of(), false, null, new ReservationAssignee(1L, "박사장", 0)));
    }

    private ItemStatusService itemStatusService() {
        return new ItemStatusService(customerReader, itemReader, maintenanceReader, CLOCK);
    }

    @Test
    @DisplayName("다른 항목 기록으로 만든 월평균이 10·07·14·17에 같은 값으로 나온다: 엔진오일 도래(DATE)·에어클리너 임박")
    void sameResultInAllFourResponses() {
        givenVehicleWithTwoItems(replace(1, AIR.itemId(), AIR_BASE, 54_000), replace(2, OIL.itemId(), OIL_BASE, 60_000));

        // API 10 (주행거리 없이)
        ItemStatusResponse status = itemStatusService().getItemStatus(SHOP, VEHICLE, null);
        ItemStatusResponse.Item oil10 = status.items().stream().filter(i -> i.itemId() == OIL.itemId()).findFirst().orElseThrow();
        ItemStatusResponse.Item air10 = status.items().stream().filter(i -> i.itemId() == AIR.itemId()).findFirst().orElseThrow();
        assertThat(oil10.nextDueDate()).isEqualTo(OIL_ESTIMATED);
        assertThat(oil10.status()).isEqualTo(ItemStatus.DUE);
        assertThat(oil10.dueReason()).isEqualTo(DueReason.DATE);
        assertThat(air10.nextDueDate()).isEqualTo(AIR_ESTIMATED);
        assertThat(air10.status()).isEqualTo(ItemStatus.SOON);
        assertThat(oil10.nextDueMileage()).isEqualTo(70_000); // 다음 km는 기준 km + 주기 km 그대로

        // API 07: 10을 주행거리 없이 부른 결과와 같은 기준
        assertThat(itemStatusService().countStatuses(SHOP, List.of(VEHICLE)).get(VEHICLE))
            .usingRecursiveComparison().ignoringFields("nextDueDate").isEqualTo(new ItemStatusService.StatusCount(1, 1));
        // 05·차량 목록의 nextDueDate(P2-E5) = API 10 항목 nextDueDate 중 가장 이른 날
        assertThat(itemStatusService().countStatuses(SHOP, List.of(VEHICLE)).get(VEHICLE).nextDueDate())
            .isEqualTo(status.items().stream().map(ItemStatusResponse.Item::nextDueDate).filter(java.util.Objects::nonNull)
                .min(java.util.Comparator.naturalOrder()).orElseThrow());

        // API 14
        TargetListResponse targets = new TargetService(customerReader, maintenanceReader, itemReader, reservationReader,
            contactReader, CLOCK).getTargets(SHOP);
        assertThat(targets.items()).hasSize(1);
        List<TargetListResponse.TargetItem> targetItems = targets.items().get(0).targetItems();
        assertThat(targetItems).extracting(TargetListResponse.TargetItem::itemId).containsExactly(OIL.itemId(), AIR.itemId());
        assertThat(targetItems).extracting(TargetListResponse.TargetItem::status).containsExactly(ItemStatus.DUE, ItemStatus.SOON);
        assertThat(targetItems).extracting(TargetListResponse.TargetItem::nextDueDate).containsExactly(OIL_ESTIMATED, AIR_ESTIMATED);

        // API 17: 같은 차량의 14와 상태·다음 정비일이 같다
        PanelResponse panel = new PanelService(reservationReader, customerReader, maintenanceReader, itemReader, CLOCK)
            .getPanel(SHOP, RESERVATION);
        assertThat(panel.itemStatuses()).extracting(PanelResponse.ItemStatusBlock::status)
            .containsExactlyElementsOf(targetItems.stream().map(TargetListResponse.TargetItem::status).toList());
        assertThat(panel.itemStatuses()).extracting(PanelResponse.ItemStatusBlock::nextDueDate)
            .containsExactlyElementsOf(targetItems.stream().map(TargetListResponse.TargetItem::nextDueDate).toList());
    }

    @Test
    @DisplayName("사용하지 않는(비활성) 항목의 기록도 월평균 점이 된다: 쓰는 항목은 엔진오일 하나뿐이어도 꺼 둔 항목의 기록이 10·07·14·17에 반영된다 (04 F-CYC-03)")
    void inactiveItemRecordsStillCount() {
        long inactiveItemId = 99L; // findActiveItems에는 없는 항목(꺼 둔 항목)이지만 그 차량의 기록은 findRecordsByVehicle에 온다
        givenVehicleWithTwoItems(replace(1, inactiveItemId, AIR_BASE, 54_000), replace(2, OIL.itemId(), OIL_BASE, 60_000));
        when(itemReader.findActiveItems(SHOP)).thenReturn(List.of(OIL));

        ItemStatusResponse.Item oil = itemStatusService().getItemStatus(SHOP, VEHICLE, null).items().get(0);
        assertThat(oil.nextDueDate()).isEqualTo(OIL_ESTIMATED);
        assertThat(oil.status()).isEqualTo(ItemStatus.DUE);

        assertThat(itemStatusService().countStatuses(SHOP, List.of(VEHICLE)).get(VEHICLE))
            .usingRecursiveComparison().ignoringFields("nextDueDate").isEqualTo(new ItemStatusService.StatusCount(1, 0));
        assertThat(new TargetService(customerReader, maintenanceReader, itemReader, reservationReader, contactReader, CLOCK)
            .getTargets(SHOP).items().get(0).targetItems())
            .extracting(TargetListResponse.TargetItem::nextDueDate).containsExactly(OIL_ESTIMATED);
        assertThat(new PanelService(reservationReader, customerReader, maintenanceReader, itemReader, CLOCK)
            .getPanel(SHOP, RESERVATION).itemStatuses())
            .extracting(PanelResponse.ItemStatusBlock::nextDueDate).containsExactly(OIL_ESTIMATED);
    }

    @Test
    @DisplayName("주행거리 기록이 1회뿐이면 네 응답 모두 기간 기준만 쓴다: 둘 다 여유라 대상이 아니고 도래·임박 수는 0 (T17)")
    void singleMileagePointKeepsDateBasedEverywhere() {
        givenVehicleWithTwoItems(replace(1, AIR.itemId(), AIR_BASE, null), replace(2, OIL.itemId(), OIL_BASE, 60_000));

        ItemStatusResponse status = itemStatusService().getItemStatus(SHOP, VEHICLE, null);
        assertThat(status.items()).extracting(ItemStatusResponse.Item::status).containsExactly(ItemStatus.AHEAD, ItemStatus.AHEAD);
        assertThat(status.items().get(0).nextDueDate()).isEqualTo(LocalDate.of(2027, 2, 1));
        assertThat(itemStatusService().countStatuses(SHOP, List.of(VEHICLE)).get(VEHICLE)).usingRecursiveComparison().ignoringFields("nextDueDate").isEqualTo(new ItemStatusService.StatusCount(0, 0));
        assertThat(new TargetService(customerReader, maintenanceReader, itemReader, reservationReader, contactReader, CLOCK)
            .getTargets(SHOP).items()).isEmpty();
        assertThat(new PanelService(reservationReader, customerReader, maintenanceReader, itemReader, CLOCK)
            .getPanel(SHOP, RESERVATION).itemStatuses())
            .extracting(PanelResponse.ItemStatusBlock::status).containsExactly(ItemStatus.AHEAD, ItemStatus.AHEAD);
    }

    @Test
    @DisplayName("방문 주행거리(10의 입력)는 월평균에 들어가지 않는다: 기록이 1회뿐이면 입력을 줘도 날짜 기준 그대로")
    void visitMileageIsNotAPoint() {
        givenVehicleWithTwoItems(replace(2, OIL.itemId(), OIL_BASE, 60_000));

        ItemStatusResponse.Item oil = itemStatusService().getItemStatus(SHOP, VEHICLE, 65_000).items().stream()
            .filter(i -> i.itemId() == OIL.itemId()).findFirst().orElseThrow();

        assertThat(oil.nextDueDate()).isEqualTo(LocalDate.of(2027, 2, 1));
        assertThat(oil.status()).isEqualTo(ItemStatus.AHEAD); // 65,000km는 기준 km + 주기 km(70,000)에 못 미친다
    }
}
