package com.wanted.chagok.screen.target.service;

import com.wanted.chagok.domain.contact.api.ContactReader;
import com.wanted.chagok.domain.contact.api.ContactRef;
import com.wanted.chagok.domain.customer.api.CustomerReader;
import com.wanted.chagok.domain.customer.api.VehicleSummary;
import com.wanted.chagok.domain.cycle.api.ItemStatus;
import com.wanted.chagok.domain.maintenance.api.MaintenanceReader;
import com.wanted.chagok.domain.reservation.api.ReservationFollowUp;
import com.wanted.chagok.domain.reservation.api.ReservationReader;
import com.wanted.chagok.domain.reservation.api.ReservationStat;
import com.wanted.chagok.screen.target.dto.BriefingResponse;
import com.wanted.chagok.screen.target.dto.BriefingResponse.Task;
import com.wanted.chagok.screen.target.dto.BriefingResponse.TaskItem;
import com.wanted.chagok.screen.target.dto.TargetListResponse;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * API 57 오늘 운영 브리핑 (P1-보완 04, 사장 전용, 계약 chagok-docs#317 issuecomment-7344348004). 저장 없이 같은 {@code screen/target}의
 * {@link TargetService}(14 판정)와 도메인 {@code api}를 읽어 업무 종류별 건수·대상을 만든다. 판정을 여기서 새로 만들지 않는다:
 * 재점검·연락함은 14, 처리 필요는 reservation({@code findNeedsAction}, D-23), 유효 예약은 reservation({@code findActiveByVehicleIds}, D-22),
 * 방문은 maintenance({@code findVisitDates}), 취소 후 미재예약은 {@link ReservationFollowUp} 한 곳(58과 같은 규칙).
 * 업무 목록에는 활성 고객·활성 차량만 싣는다(비활성·익명화는 연락·예약할 수 없음). 연락처는 싣지 않는다.
 */
@Service
@Transactional(readOnly = true)
public class BriefingService {

    /** 미연락·연락 후 미예약·취소 후 미재예약의 「최근」 = 오늘 포함 30일(연락함 꼬리표 D-59와 같은 길이) */
    static final int RECENT_DAYS = 30;
    static final int LIST_LIMIT = 20;
    static final int SLOT_DAYS = 7;
    /** 「연락 후 미예약」으로 보는 가장 최근 연락 결과 — 예약함·이미 정비함·번호 오류·연락 거부는 다시 권할 대상이 아니다 */
    private static final Set<String> NO_RESERVATION_RESULTS = Set.of("ABSENT", "CONTACTED");
    static final String SLOT_HINT = "등록 예약이 적은 날에 재점검 방문을 제안해 볼 수 있습니다. 예약 가능 여부는 정비소 일정으로 확인하세요.";

    private final TargetService targetService;
    private final ReservationReader reservationReader;
    private final ContactReader contactReader;
    private final CustomerReader customerReader;
    private final MaintenanceReader maintenanceReader;
    private final Clock clock;

    public BriefingService(TargetService targetService, ReservationReader reservationReader, ContactReader contactReader,
                           CustomerReader customerReader, MaintenanceReader maintenanceReader, Clock clock) {
        this.targetService = targetService;
        this.reservationReader = reservationReader;
        this.contactReader = contactReader;
        this.customerReader = customerReader;
        this.maintenanceReader = maintenanceReader;
        this.clock = clock;
    }

    // LIMIT: 14 대상 목록·최근 30일 연락·예약을 한 번씩 읽어 메모리에서 묶는다(정비소당 차량 수백 대 이하 가정, 14와 같음)
    public BriefingResponse getBriefing(long shopId) {
        LocalDate today = LocalDate.now(clock);
        LocalDateTime recentFrom = today.minusDays(RECENT_DAYS - 1L).atStartOfDay();
        LocalDateTime tomorrow = today.plusDays(1).atStartOfDay();
        Set<Long> customers = new HashSet<>();

        TargetListResponse targets = targetService.getTargets(shopId);
        Task due = notContacted(targets, ItemStatus.DUE, customers);
        List<Task> tasks = List.of(
            pastDue(shopId),
            due,
            notContacted(targets, ItemStatus.SOON, customers),
            contactedNoReservation(shopId, recentFrom, tomorrow, customers),
            canceledNotRebooked(shopId, recentFrom, tomorrow, customers),
            new Task("TODAY_RESERVATIONS", reservationReader.findByDate(shopId, today).countExcludingCancelled(), 0,
                "RESERVATION", "오늘 예약(취소 제외)", List.of()));
        return new BriefingResponse(today, tasks, customers.size(), slots(shopId, today, due.count() > 0));
    }

    private Task pastDue(long shopId) {
        List<ReservationStat> needs = reservationReader.findNeedsAction(shopId);
        Map<Long, VehicleSummary> summaries = customerReader.findVehicleSummaries(shopId,
            needs.stream().map(ReservationStat::vehicleId).collect(Collectors.toSet()));
        List<TaskItem> items = needs.stream().limit(LIST_LIMIT)
            .map(r -> {
                VehicleSummary v = summaries.get(r.vehicleId());
                return new TaskItem(r.reservationId(), v == null ? 0 : v.customerId(), v == null ? "" : v.customerName(),
                    r.vehicleId(), v == null ? "" : v.plateNumber(), r.reservedAt().toLocalDate());
            })
            .toList();
        int vehicles = (int) needs.stream().map(ReservationStat::vehicleId).distinct().count();
        return new Task("PAST_DUE_RESERVATION", needs.size(), vehicles, "RESERVATION",
            "예약 시각이 지났는데 방문 접수·완료·취소·노쇼 처리가 되지 않은 예약", items);
    }

    /**
     * 14 대상 중 유효 예약 없음 + 최근 30일 연락 기록 없음(14 {@code contactedAt} null). DUE면 도래 항목이 있는 차량,
     * SOON이면 임박 항목만 있는 차량. 건수는 차량, 대상 수는 고객(한 고객의 차량 여럿은 한 명).
     */
    private static Task notContacted(TargetListResponse targets, ItemStatus kind, Set<Long> customers) {
        List<TargetListResponse.Item> matched = targets.items().stream()
            .filter(item -> notContactedKind(item) == kind)
            .toList();
        matched.forEach(item -> customers.add(item.customerId()));
        List<TaskItem> items = matched.stream().limit(LIST_LIMIT)
            .map(item -> new TaskItem(null, item.customerId(), item.customerName(), item.vehicleId(), item.plateNumber(),
                item.targetItems().stream().map(TargetListResponse.TargetItem::nextDueDate).filter(Objects::nonNull)
                    .min(Comparator.naturalOrder()).orElse(null)))
            .toList();
        int distinct = (int) matched.stream().map(TargetListResponse.Item::customerId).distinct().count();
        return kind == ItemStatus.DUE
            ? new Task("DUE_NOT_CONTACTED", matched.size(), distinct, "CUSTOMER",
                "재점검 기한이 지났는데(도래) 예약이 없고 최근 30일 연락 기록이 없는 차량", items)
            : new Task("SOON_NOT_CONTACTED", matched.size(), distinct, "CUSTOMER",
                "재점검이 다가오는데(임박) 예약이 없고 최근 30일 연락 기록이 없는 차량", items);
    }

    /** 미연락 대상이면 그 차량의 가장 급한 상태(도래 우선), 아니면 null */
    private static ItemStatus notContactedKind(TargetListResponse.Item item) {
        if (item.activeReservation() != null || item.contactedAt() != null) {
            return null;
        }
        return item.targetItems().stream().anyMatch(t -> t.status() == ItemStatus.DUE) ? ItemStatus.DUE : ItemStatus.SOON;
    }

    /**
     * 최근 30일 안 가장 최근 연락 결과가 부재·연락함이고, 그 연락 뒤 그 고객 차량에 예약이 새로 생기지 않았으며(등록 시각 기준)
     * 지금 유효 예약도 없는 활성 고객.
     */
    private Task contactedNoReservation(long shopId, LocalDateTime from, LocalDateTime toExclusive, Set<Long> customers) {
        Map<Long, ContactRef> latest = new LinkedHashMap<>();
        // 연락 시각 순으로 오므로 나중 것이 덮어 가장 최근 기록이 남는다
        contactReader.findContactsInPeriod(shopId, from, toExclusive).forEach(c -> latest.put(c.customerId(), c));
        latest.values().removeIf(c -> !NO_RESERVATION_RESULTS.contains(c.result()));
        if (latest.isEmpty()) {
            return new Task("CONTACTED_NO_RESERVATION", 0, 0, "CUSTOMER", CONTACTED_REASON, List.of());
        }
        Map<Long, List<Long>> vehiclesByCustomer = new HashMap<>();
        customerReader.findVehicleCustomerIds(shopId).forEach((vehicleId, customerId) -> {
            if (latest.containsKey(customerId)) {
                vehiclesByCustomer.computeIfAbsent(customerId, k -> new ArrayList<>()).add(vehicleId);
            }
        });
        Set<Long> vehicleIds = vehiclesByCustomer.values().stream().flatMap(List::stream).collect(Collectors.toSet());
        Map<Long, VehicleSummary> workable = customerReader.findWorkableVehicleSummaries(shopId, vehicleIds);
        Set<Long> active = reservationReader.findActiveByVehicleIds(shopId, vehicleIds).keySet();
        Map<Long, List<ReservationStat>> reservationsByVehicle = reservationReader.findStatsByVehicleIds(shopId, vehicleIds).stream()
            .collect(Collectors.groupingBy(ReservationStat::vehicleId));

        List<TaskItem> matched = new ArrayList<>();
        latest.values().stream()
            .sorted(Comparator.comparing(ContactRef::contactedAt).reversed())
            .forEach(contact -> {
                List<Long> vehicles = vehiclesByCustomer.getOrDefault(contact.customerId(), List.of()).stream().sorted().toList();
                VehicleSummary first = vehicles.stream().map(workable::get).filter(Objects::nonNull).findFirst().orElse(null);
                if (first == null || vehicles.stream().anyMatch(active::contains)) {
                    return;
                }
                boolean bookedAfter = vehicles.stream()
                    .flatMap(v -> reservationsByVehicle.getOrDefault(v, List.of()).stream())
                    .anyMatch(r -> r.createdAt() != null && r.createdAt().isAfter(contact.contactedAt()));
                if (!bookedAfter) {
                    matched.add(new TaskItem(null, contact.customerId(), first.customerName(), first.vehicleId(),
                        first.plateNumber(), contact.contactedAt().toLocalDate()));
                }
            });
        matched.forEach(item -> customers.add(item.customerId()));
        return new Task("CONTACTED_NO_RESERVATION", matched.size(), matched.size(), "CUSTOMER", CONTACTED_REASON,
            matched.stream().limit(LIST_LIMIT).toList());
    }

    private static final String CONTACTED_REASON = "최근 30일 안 마지막 연락이 부재·연락함인데 그 뒤 예약이 생기지 않은 고객";

    /** 최근 30일 안 예약 시각의 취소 예약 차량 중 그 뒤 취소 아닌 예약·방문이 확인되지 않는 활성 차량(취소 처리 시각 미사용, ㉑ 전) */
    private Task canceledNotRebooked(long shopId, LocalDateTime from, LocalDateTime toExclusive, Set<Long> customers) {
        List<ReservationStat> canceled = reservationReader.findStatsInPeriod(shopId, from, toExclusive).stream()
            .filter(ReservationStat::canceled).toList();
        Set<Long> vehicleIds = canceled.stream().map(ReservationStat::vehicleId).collect(Collectors.toSet());
        Map<Long, ReservationStat> notRebooked = vehicleIds.isEmpty() ? Map.of() : ReservationFollowUp.notRebooked(canceled,
            reservationReader.findStatsByVehicleIds(shopId, vehicleIds), maintenanceReader.findVisitDates(shopId, vehicleIds));
        Map<Long, VehicleSummary> workable = customerReader.findWorkableVehicleSummaries(shopId, notRebooked.keySet());
        List<TaskItem> matched = notRebooked.values().stream()
            .filter(r -> workable.containsKey(r.vehicleId()))
            .map(r -> {
                VehicleSummary v = workable.get(r.vehicleId());
                return new TaskItem(null, v.customerId(), v.customerName(), v.vehicleId(), v.plateNumber(), r.reservedAt().toLocalDate());
            })
            .toList();
        matched.forEach(item -> customers.add(item.customerId()));
        return new Task("CANCELED_NOT_REBOOKED", matched.size(), matched.size(), "VEHICLE",
            "최근 30일 안 예약이 취소됐는데 그 뒤 예약·방문이 확인되지 않은 차량(같은 정비 목적인지는 알 수 없음)",
            matched.stream().limit(LIST_LIMIT).toList());
    }

    /** 내일부터 7일의 날짜별 등록 예약 수(취소 제외). 영업시간·수용량이 없어 「예약 가능」이 아니라 「등록 예약이 적은 날」만 알린다 */
    private BriefingResponse.Slots slots(long shopId, LocalDate today, boolean hasDue) {
        LocalDate first = today.plusDays(1);
        Map<LocalDate, Integer> counts = new TreeMap<>();
        for (int i = 0; i < SLOT_DAYS; i++) {
            counts.put(first.plusDays(i), 0);
        }
        reservationReader.findStatsInPeriod(shopId, first.atStartOfDay(), first.plusDays(SLOT_DAYS).atStartOfDay()).stream()
            .filter(r -> !r.canceled())
            .forEach(r -> counts.merge(r.reservedAt().toLocalDate(), 1, Integer::sum));
        int min = counts.values().stream().mapToInt(Integer::intValue).min().orElse(0);
        List<LocalDate> lowest = counts.entrySet().stream().filter(e -> e.getValue() == min).map(Map.Entry::getKey).toList();
        List<BriefingResponse.Day> days = counts.entrySet().stream()
            .map(e -> new BriefingResponse.Day(e.getKey(), e.getValue())).toList();
        return new BriefingResponse.Slots(days, lowest, hasDue ? SLOT_HINT : null);
    }
}
