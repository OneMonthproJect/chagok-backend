package com.wanted.chagok.screen.target.service;

import com.wanted.chagok.domain.contact.api.ContactReader;
import com.wanted.chagok.domain.contact.api.ContactRef;
import com.wanted.chagok.domain.customer.api.CustomerReader;
import com.wanted.chagok.domain.customer.api.VehicleSummary;
import com.wanted.chagok.domain.cycle.api.ItemStatus;
import com.wanted.chagok.domain.maintenance.api.MaintenanceReader;
import com.wanted.chagok.domain.part.api.PartStockReader;
import com.wanted.chagok.domain.reservation.api.ReservationReader;
import com.wanted.chagok.domain.reservation.api.ReservationStat;
import com.wanted.chagok.domain.shop.api.BusinessCalendar;
import com.wanted.chagok.domain.shop.api.HoursConflictReason;
import com.wanted.chagok.domain.shop.api.ShopReader;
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
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * API 57 오늘 운영 브리핑 (P1-보완 04, 사장 전용, 계약 chagok-docs#317 issuecomment-7344348004). 저장 없이 같은 {@code screen/target}의
 * {@link TargetService}(14 판정)와 도메인 {@code api}를 읽어 업무 종류별 건수·대상을 만든다. 판정을 여기서 새로 만들지 않는다:
 * 재점검·연락함은 14, 처리 필요는 reservation({@code findNeedsAction}, D-23), 유효 예약은 reservation({@code findActiveByVehicleIds}, D-22),
 * 방문은 maintenance({@code findVisitDates}), 취소 후 미재예약은 reservation({@code findCanceledNotRebooked}) 한 곳(58과 같은 규칙).
 * 업무 목록에는 활성 고객·활성 차량만 싣는다(비활성·익명화는 연락·예약할 수 없음). 연락처는 싣지 않는다.
 *
 * <p>P2-E2 확장(chagok-docs#335 issuecomment-7406155741, 더하기만): 노쇼 후 미예약은 같은 판정(reservation {@code findNoShowNotRebooked})
 * + 연락 기록 제외, 재고 요약은 part({@code PartStockReader}, 75와 같은 경계), 7일 휴무는 shop({@code BusinessCalendar.conflictAt}, 16·19와 같은 판정).
 */
@Service
@Transactional(readOnly = true)
public class BriefingService {

    /** 미연락·연락 후 미예약·취소 후 미재예약의 「최근」 = 오늘 포함 30일(연락함 꼬리표 D-59와 같은 길이) */
    static final int RECENT_DAYS = 30;
    static final int LIST_LIMIT = 20;
    static final int SLOT_DAYS = 7;
    /** 58 {@code reservations.byStatus}와 같은 5개 상태(08 0.4), 0이어도 싣는다 */
    static final List<String> STATUSES = List.of("RESERVED", "IN_PROGRESS", "COMPLETED", "CANCELED", "NO_SHOW");
    static final String TODAY_KEY = "TODAY_RESERVATIONS";
    static final String SLOT_HINT = "등록 예약이 적은 날에 재점검 방문을 제안해 볼 수 있습니다. 예약 가능 여부는 정비소 일정으로 확인하세요.";

    private final TargetService targetService;
    private final ReservationReader reservationReader;
    private final ContactReader contactReader;
    private final CustomerReader customerReader;
    private final MaintenanceReader maintenanceReader;
    private final PartStockReader partStockReader;
    private final ShopReader shopReader;
    private final Clock clock;

    public BriefingService(TargetService targetService, ReservationReader reservationReader, ContactReader contactReader,
                           CustomerReader customerReader, MaintenanceReader maintenanceReader, PartStockReader partStockReader,
                           ShopReader shopReader, Clock clock) {
        this.targetService = targetService;
        this.reservationReader = reservationReader;
        this.contactReader = contactReader;
        this.customerReader = customerReader;
        this.maintenanceReader = maintenanceReader;
        this.partStockReader = partStockReader;
        this.shopReader = shopReader;
        this.clock = clock;
    }

    // LIMIT: 14 대상 목록·최근 30일 연락·예약을 한 번씩 읽어 메모리에서 묶는다(정비소당 차량 수백 대 이하 가정, 14와 같음)
    public BriefingResponse getBriefing(long shopId) {
        LocalDate today = LocalDate.now(clock);
        LocalDateTime recentFrom = today.minusDays(RECENT_DAYS - 1L).atStartOfDay();
        LocalDateTime tomorrow = today.plusDays(1).atStartOfDay();
        Set<Long> customers = new HashSet<>();
        // 최근 30일(오늘 포함) 예약·연락을 한 번씩 읽어 취소·노쇼 후속과 오늘 요약에 같이 쓴다
        List<ReservationStat> recent = reservationReader.findStatsInPeriod(shopId, recentFrom, tomorrow);
        List<ContactRef> recentContacts = contactReader.findContactsInPeriod(shopId, recentFrom, tomorrow);
        List<ReservationStat> canceled = recent.stream().filter(ReservationStat::canceled).toList();
        List<ReservationStat> noShows = recent.stream().filter(ReservationStat::noShow).toList();
        Set<Long> followUpVehicles = new HashSet<>();
        canceled.forEach(r -> followUpVehicles.add(r.vehicleId()));
        noShows.forEach(r -> followUpVehicles.add(r.vehicleId()));
        Map<Long, List<LocalDate>> visits = followUpVehicles.isEmpty() ? Map.of()
            : maintenanceReader.findVisitDates(shopId, followUpVehicles);
        BriefingResponse.Today todaySummary = today(today, recent, recentContacts);

        TargetListResponse targets = targetService.getTargets(shopId);
        Task due = notContacted(targets, ItemStatus.DUE, customers);
        List<Task> tasks = List.of(
            pastDue(shopId),
            due,
            notContacted(targets, ItemStatus.SOON, customers),
            contactedNoReservation(shopId, customers),
            canceledNotRebooked(shopId, canceled, visits, customers),
            noShowNotFollowed(shopId, noShows, visits, recentContacts, customers),
            // 계약 1장: 오늘 예약 건수 = today.byStatus 합계 − CANCELED (같은 재료에서 센다)
            new Task(TODAY_KEY, todaySummary.byStatus().values().stream().mapToInt(Integer::intValue).sum()
                - todaySummary.byStatus().get("CANCELED"), 0, "RESERVATION", "오늘 예약(취소 제외)", List.of()));
        PartStockReader.StockSummary stock = partStockReader.summarize(shopId);
        return new BriefingResponse(today, todaySummary, tasks, topTask(tasks), customers.size(),
            new BriefingResponse.Inventory(stock.total(), stock.out(), stock.low()), slots(shopId, today, due.count() > 0));
    }

    /** 예약 시각이 오늘인 예약의 상태별 건수(5개, 0 포함 — 58 {@code byStatus}와 같은 방식)와 연락 시각이 오늘인 연락 수(결과 무관) */
    private static BriefingResponse.Today today(LocalDate today, List<ReservationStat> recent, List<ContactRef> recentContacts) {
        Map<String, Integer> byStatus = new LinkedHashMap<>();
        STATUSES.forEach(s -> byStatus.put(s, 0));
        recent.stream().filter(r -> r.reservedAt().toLocalDate().equals(today))
            .forEach(r -> byStatus.merge(r.status(), 1, Integer::sum));
        int contacts = (int) recentContacts.stream().filter(c -> c.contactedAt().toLocalDate().equals(today)).count();
        return new BriefingResponse.Today(byStatus, contacts);
    }

    /** 계약 3장: 업무 순서대로 건수가 0보다 큰 첫 업무(오늘 예약 제외), 모두 0이면 null */
    private static String topTask(List<Task> tasks) {
        return tasks.stream().filter(t -> !TODAY_KEY.equals(t.key()) && t.count() > 0).map(Task::key).findFirst().orElse(null);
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
        // 단위가 예약이라 대상 수 = 예약 건수(예약은 중복이 없다). 차량 수가 아니다 — PM 확정 chagok-docs#315 issuecomment-7365068668 ②
        // 비활성·익명화 고객의 예약도 넣는다(처리 필요는 D-23·POL-94대로 상태·시간으로만 정함, 같은 확정 ①)
        return new Task("PAST_DUE_RESERVATION", needs.size(), needs.size(), "RESERVATION",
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
                earliestDueDate(item)))
            .toList();
        int distinct = (int) matched.stream().map(TargetListResponse.Item::customerId).distinct().count();
        return kind == ItemStatus.DUE
            ? new Task("DUE_NOT_CONTACTED", matched.size(), distinct, "CUSTOMER",
                "재점검 기한이 지났는데(도래) 예약이 없고 최근 30일 연락 기록이 없는 차량", items)
            : new Task("SOON_NOT_CONTACTED", matched.size(), distinct, "CUSTOMER",
                "재점검이 다가오는데(임박) 예약이 없고 최근 30일 연락 기록이 없는 차량", items);
    }

    /**
     * 08 8.9 {@code tasks[].items[].date}(null 없음) — 그 차량 대상 항목의 가장 이른 다음 정비일. 14 대상 항목은 도래·임박뿐이고(TargetService),
     * cycle은 미확인일 때만 다음 정비일을 비우므로 값이 늘 있다. 없으면 그 전제가 깨진 것이라 null을 내보내지 않고 실패시킨다.
     */
    private static LocalDate earliestDueDate(TargetListResponse.Item item) {
        return item.targetItems().stream().map(TargetListResponse.TargetItem::nextDueDate).filter(Objects::nonNull)
            .min(Comparator.naturalOrder())
            .orElseThrow(() -> new IllegalStateException(
                "도래·임박 대상 항목에 다음 정비일이 없습니다(cycle 결과 전제 위반): vehicleId=" + item.vehicleId()));
    }

    /** 미연락 대상이면 그 차량의 가장 급한 상태(도래 우선), 아니면 null */
    private static ItemStatus notContactedKind(TargetListResponse.Item item) {
        if (item.activeReservation() != null || item.contactedAt() != null) {
            return null;
        }
        return item.targetItems().stream().anyMatch(t -> t.status() == ItemStatus.DUE) ? ItemStatus.DUE : ItemStatus.SOON;
    }

    /**
     * 최근 30일 안 가장 최근 연락 결과가 부재·연락함이고(contact {@code findRecentNoReservationCandidates}), 지금 유효 예약도 그 연락 뒤
     * 등록된 예약도 없는(reservation {@code findKeysBookedSince}) 활성 고객. 58 제안 R3가 같은 두 판정을 같은 순서로 쓴다(#315 ③).
     */
    private Task contactedNoReservation(long shopId, Set<Long> customers) {
        List<ContactRef> candidates = contactReader.findRecentNoReservationCandidates(shopId);
        if (candidates.isEmpty()) {
            return new Task("CONTACTED_NO_RESERVATION", 0, 0, "CUSTOMER", CONTACTED_REASON, List.of());
        }
        Map<Long, LocalDateTime> contactedAt = new HashMap<>();
        candidates.forEach(c -> contactedAt.put(c.customerId(), c.contactedAt()));
        Map<Long, List<Long>> vehiclesByCustomer = new HashMap<>();
        customerReader.findVehicleCustomerIds(shopId).forEach((vehicleId, customerId) -> {
            if (contactedAt.containsKey(customerId)) {
                vehiclesByCustomer.computeIfAbsent(customerId, k -> new ArrayList<>()).add(vehicleId);
            }
        });
        Set<Long> vehicleIds = vehiclesByCustomer.values().stream().flatMap(List::stream).collect(Collectors.toSet());
        Map<Long, VehicleSummary> workable = customerReader.findWorkableVehicleSummaries(shopId, vehicleIds);
        Set<Long> booked = reservationReader.findKeysBookedSince(shopId, contactedAt, vehiclesByCustomer);

        List<TaskItem> matched = new ArrayList<>();
        candidates.forEach(contact -> {   // 연락 시각이 늦은 순
            List<Long> vehicles = vehiclesByCustomer.getOrDefault(contact.customerId(), List.of()).stream().sorted().toList();
            VehicleSummary first = vehicles.stream().map(workable::get).filter(Objects::nonNull).findFirst().orElse(null);
            if (first != null && !booked.contains(contact.customerId())) {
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
    private Task canceledNotRebooked(long shopId, List<ReservationStat> canceled, Map<Long, List<LocalDate>> visits,
                                     Set<Long> customers) {
        Map<Long, ReservationStat> notRebooked = canceled.isEmpty() ? Map.of()
            : reservationReader.findCanceledNotRebooked(shopId, canceled, visits);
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

    /**
     * 노쇼 후 미예약 (P2-E2 확장 2장): 최근 30일 안 예약 시각의 노쇼 차량 중 그 뒤 예약·방문이 없고(reservation 판정 한 곳) 활성 고객의 활성 차량이며,
     * 그 고객의 연락 기록 가운데 기준 노쇼 예약 시각과 같거나 늦은 것이 없는 차량. 연락 기록은 최근 30일 것으로 충분하다(기준 노쇼가 그 안에 있음).
     * 목록은 기준 노쇼 예약 시각이 늦은 순(reservation 반환 순서 그대로).
     */
    private Task noShowNotFollowed(long shopId, List<ReservationStat> noShows, Map<Long, List<LocalDate>> visits,
                                   List<ContactRef> recentContacts, Set<Long> customers) {
        Map<Long, ReservationStat> notRebooked = noShows.isEmpty() ? Map.of()
            : reservationReader.findNoShowNotRebooked(shopId, noShows, visits);
        Map<Long, VehicleSummary> workable = customerReader.findWorkableVehicleSummaries(shopId, notRebooked.keySet());
        Map<Long, LocalDateTime> lastContact = new HashMap<>();
        recentContacts.forEach(c -> lastContact.merge(c.customerId(), c.contactedAt(), (a, b) -> a.isAfter(b) ? a : b));
        List<TaskItem> matched = notRebooked.values().stream()
            .filter(r -> workable.containsKey(r.vehicleId()))
            .filter(r -> {
                LocalDateTime contacted = lastContact.get(workable.get(r.vehicleId()).customerId());
                return contacted == null || contacted.isBefore(r.reservedAt());
            })
            .map(r -> {
                VehicleSummary v = workable.get(r.vehicleId());
                return new TaskItem(null, v.customerId(), v.customerName(), v.vehicleId(), v.plateNumber(), r.reservedAt().toLocalDate());
            })
            .toList();
        matched.forEach(item -> customers.add(item.customerId()));
        return new Task("NO_SHOW_NOT_FOLLOWED", matched.size(), matched.size(), "VEHICLE",
            "최근 30일 안 노쇼였는데 그 뒤 예약·방문·연락이 확인되지 않은 차량", matched.stream().limit(LIST_LIMIT).toList());
    }

    /**
     * 내일부터 7일의 날짜별 등록 예약 수(취소 제외). 수용량이 없어 「예약 가능」이 아니라 「등록 예약이 적은 날」만 알린다.
     * 운영시간을 설정한 정비소면 정기 휴무 요일·임시 휴무 날짜를 {@code closed}로 표시하고 「적은 날」에서 뺀다(확장 5장, 판정은 shop 한 곳).
     */
    private BriefingResponse.Slots slots(long shopId, LocalDate today, boolean hasDue) {
        LocalDate first = today.plusDays(1);
        Map<LocalDate, Integer> counts = new TreeMap<>();
        for (int i = 0; i < SLOT_DAYS; i++) {
            counts.put(first.plusDays(i), 0);
        }
        reservationReader.findStatsInPeriod(shopId, first.atStartOfDay(), first.plusDays(SLOT_DAYS).atStartOfDay()).stream()
            .filter(r -> !r.canceled())
            .forEach(r -> counts.merge(r.reservedAt().toLocalDate(), 1, Integer::sum));
        Optional<BusinessCalendar> calendar = shopReader.findCalendar(shopId);
        List<BriefingResponse.Day> days = counts.entrySet().stream()
            .map(e -> new BriefingResponse.Day(e.getKey(), e.getValue(), closed(calendar, e.getKey()))).toList();
        List<BriefingResponse.Day> open = days.stream().filter(d -> !d.closed()).toList();
        int min = open.stream().mapToInt(BriefingResponse.Day::count).min().orElse(0);
        List<LocalDate> lowest = open.stream().filter(d -> d.count() == min).map(BriefingResponse.Day::date).toList();
        return new BriefingResponse.Slots(days, lowest, hasDue ? SLOT_HINT : null);
    }

    /** 그날 하루가 쉬는 날인지 — 00:00 시각의 판정이 임시 휴무·정기 휴무면 그날 전체가 쉰다. 운영시간 미설정이면 false */
    private static boolean closed(Optional<BusinessCalendar> calendar, LocalDate date) {
        return calendar.flatMap(c -> c.conflictAt(date.atStartOfDay()))
            .filter(reason -> reason == HoursConflictReason.CLOSURE || reason == HoursConflictReason.CLOSED_DAY)
            .isPresent();
    }
}
