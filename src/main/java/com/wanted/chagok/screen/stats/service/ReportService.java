package com.wanted.chagok.screen.stats.service;

import com.wanted.chagok.domain.account.api.StaffReader;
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
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.screen.stats.dto.ReportResponse;
import com.wanted.chagok.screen.stats.dto.ReportResponse.Suggestion;
import com.wanted.chagok.screen.stats.service.CustomerStatsService.VisitStats;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * API 58 운영 분석 (P1-보완 04, 사장 전용, 계약 chagok-docs#317 issuecomment-7344348004). 저장 없이 도메인 {@code api}를 읽어 산식 표대로
 * 센다. 방문·재방문은 30과 같은 {@link CustomerStatsService#visitStats}, 취소 후 미재예약은 57과 같은 reservation {@code findCanceledNotRebooked}.
 * 업무 목록·제안(취소 후 미재예약·R2·R3)은 57처럼 활성 고객·활성 차량만 센다(계약 0장 — 익명화·비활성은 연락·예약할 수 없음).
 * 분모가 0이면 비율은 null, 표본(기간 예약 취소 제외) 10건 미만이면 경향 제안을 만들지 않는다. 영업시간·휴무·수용량 데이터가 없어
 * 「가동률」·「예약 가능」을 계산하지 않는다.
 */
@Service
@Transactional(readOnly = true)
public class ReportService {

    static final int DEFAULT_DAYS = 30;
    static final int MAX_DAYS = 92;
    static final int SAMPLE_MIN = 10;
    static final int CONVERSION_DAYS = 14;
    static final int LIST_LIMIT = 20;
    static final double WEEKDAY_SKEW = 2.0;
    static final double ASSIGNEE_SHARE = 0.6;
    private static final List<String> STATUSES = List.of("RESERVED", "IN_PROGRESS", "COMPLETED", "CANCELED", "NO_SHOW");
    private static final List<String> RESULTS = List.of("RESERVED", "ABSENT", "ALREADY_DONE", "CONTACTED", "WRONG_NUMBER", "REFUSED");
    private static final List<String> RECORD_TYPES = List.of("REPLACE", "INSPECT", "EXTERNAL", "DECLINE");
    private static final Map<DayOfWeek, String> WEEKDAY_NAMES = Map.of(DayOfWeek.MONDAY, "월", DayOfWeek.TUESDAY, "화",
        DayOfWeek.WEDNESDAY, "수", DayOfWeek.THURSDAY, "목", DayOfWeek.FRIDAY, "금", DayOfWeek.SATURDAY, "토", DayOfWeek.SUNDAY, "일");

    private final ReservationReader reservationReader;
    private final ContactReader contactReader;
    private final CustomerReader customerReader;
    private final MaintenanceReader maintenanceReader;
    private final ItemReader itemReader;
    private final StaffReader staffReader;
    private final CustomerStatsService customerStatsService;
    private final Clock clock;

    public ReportService(ReservationReader reservationReader, ContactReader contactReader, CustomerReader customerReader,
                         MaintenanceReader maintenanceReader, ItemReader itemReader, StaffReader staffReader,
                         CustomerStatsService customerStatsService, Clock clock) {
        this.reservationReader = reservationReader;
        this.contactReader = contactReader;
        this.customerReader = customerReader;
        this.maintenanceReader = maintenanceReader;
        this.itemReader = itemReader;
        this.staffReader = staffReader;
        this.customerStatsService = customerStatsService;
        this.clock = clock;
    }

    /**
     * 확인 순서: DB 날짜 범위(1000~9999년) 밖 400(그 쿼리) → {@code from} > {@code to} 400(from) → 기간 92일 초과 400(from) → 집계.
     * 생략하면 오늘까지 30일.
     * 이전 기간 = 같은 길이의 바로 앞 기간.
     */
    // LIMIT: 기간(최대 92일) 예약·연락과 정비소 차량의 방문을 한 번씩 읽어 메모리에서 센다(정비소당 기록 수천 건 이하 가정)
    public ReportResponse report(long shopId, LocalDate from, LocalDate to) {
        LocalDate today = LocalDate.now(clock);
        LocalDate end = to != null ? to : today;
        LocalDate start = from != null ? from : end.minusDays(DEFAULT_DAYS - 1L);
        // DB DATETIME이 받는 범위(1000~9999년) 밖이면 쿼리 전에 400 — 아주 먼 날짜로 500이 나지 않게
        if (outOfDbRange(from)) {
            throw BusinessException.invalidField("from", "날짜를 확인해 주세요.");
        }
        if (outOfDbRange(to)) {
            throw BusinessException.invalidField("to", "날짜를 확인해 주세요.");
        }
        if (start.isAfter(end)) {
            throw BusinessException.invalidField("from", "시작일은 종료일보다 늦을 수 없습니다.");
        }
        // long으로 비교한다 — int로 먼저 자르면 아주 긴 기간이 감겨 92일 검사를 지나갈 수 있다
        long span = ChronoUnit.DAYS.between(start, end) + 1;
        if (span > MAX_DAYS) {
            throw BusinessException.invalidField("from", "기간은 " + MAX_DAYS + "일 이내로 골라 주세요.");
        }
        int days = (int) span;
        LocalDate prevEnd = start.minusDays(1);
        LocalDate prevStart = prevEnd.minusDays(days - 1L);
        LocalDateTime now = LocalDateTime.now(clock);

        List<ReservationStat> reservations = reservationReader.findStatsInPeriod(shopId, start.atStartOfDay(), end.plusDays(1).atStartOfDay());
        List<ReservationStat> previous = reservationReader.findStatsInPeriod(shopId, prevStart.atStartOfDay(), start.atStartOfDay());
        List<ReservationStat> live = reservations.stream().filter(r -> !r.canceled()).toList();
        boolean sample = live.size() >= SAMPLE_MIN;

        ReportResponse.Reservations reservationStats = reservationStats(reservations, previous, now);
        List<ReportResponse.WeekdayCount> byWeekday = byWeekday(live, start, end);
        List<ReportResponse.DayCount> byDay = byDay(reservations, start, end);
        List<ReportResponse.WeekdayHourCount> byWeekdayHour = live.stream()
            .collect(Collectors.groupingBy(r -> r.reservedAt().getDayOfWeek().getValue() * 100 + r.reservedAt().getHour(), TreeMap::new,
                Collectors.counting()))
            .entrySet().stream()
            .map(e -> new ReportResponse.WeekdayHourCount(DayOfWeek.of(e.getKey() / 100).name(), e.getKey() % 100, e.getValue()))
            .toList();
        List<ReportResponse.HourCount> byHour = live.stream()
            .collect(Collectors.groupingBy(r -> r.reservedAt().getHour(), TreeMap::new, Collectors.counting()))
            .entrySet().stream().map(e -> new ReportResponse.HourCount(e.getKey(), e.getValue())).toList();
        VisitStats visitStats = customerStatsService.visitStats(shopId, start, end);
        ReportResponse.Visits visits = new ReportResponse.Visits(visitStats.visits(), visitStats.visitedVehicles(),
            visitStats.visitedCustomers(), visitStats.returningCustomers(), rate(visitStats.returningCustomers(), visitStats.visitedCustomers()));
        ReportResponse.Contacts contacts = contacts(shopId, start, end);
        ReportResponse.CanceledNotRebooked canceled = canceledNotRebooked(shopId, reservations);
        List<ReportResponse.AssigneeCount> byAssignee = byAssignee(shopId, live);
        List<ReportResponse.ItemCount> byItem = byItem(shopId, start, end);

        List<Suggestion> suggestions = suggestions(shopId, sample, canceled, contacts, byWeekday, byAssignee, live.size());
        return new ReportResponse(new ReportResponse.Period(start, end, days), new ReportResponse.Period(prevStart, prevEnd, days),
            sample, reservationStats, byDay, byWeekday, byHour, byWeekdayHour, visits, contacts, canceled, byAssignee, byItem, suggestions);
    }

    private static ReportResponse.Reservations reservationStats(List<ReservationStat> reservations, List<ReservationStat> previous,
                                                                LocalDateTime now) {
        Map<String, Long> byStatus = new LinkedHashMap<>();
        STATUSES.forEach(s -> byStatus.put(s, 0L));
        reservations.forEach(r -> byStatus.merge(r.status(), 1L, Long::sum));
        long total = reservations.size();
        long canceled = byStatus.get("CANCELED");
        // 노쇼율 분모: 예약 시각이 지난 예약 중 취소 아닌 것(아직 오지 않은 예약은 노쇼가 될 수 없다)
        long past = reservations.stream().filter(r -> !r.canceled() && r.reservedAt().isBefore(now)).count();
        long previousCanceled = previous.stream().filter(ReservationStat::canceled).count();
        Map<String, Double> byStatusRate = new LinkedHashMap<>();
        byStatus.forEach((status, count) -> byStatusRate.put(status, rate(count, total)));
        return new ReportResponse.Reservations(total, byStatus, byStatusRate, rate(canceled, total), rate(byStatus.get("NO_SHOW"), past),
            previous.size(), previousCanceled, total - previous.size());
    }

    /** 날짜별 예약(취소 제외)·취소 수 — 기간의 모든 날짜를 0으로 채워 선 그래프가 끊기지 않게 한다 */
    private static List<ReportResponse.DayCount> byDay(List<ReservationStat> reservations, LocalDate start, LocalDate end) {
        Map<LocalDate, long[]> counts = new TreeMap<>();
        for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
            counts.put(d, new long[2]);
        }
        reservations.forEach(r -> {
            long[] c = counts.get(r.reservedAt().toLocalDate());
            if (c != null) {
                c[r.canceled() ? 1 : 0]++;
            }
        });
        return counts.entrySet().stream().map(e -> new ReportResponse.DayCount(e.getKey(), e.getValue()[0], e.getValue()[1])).toList();
    }

    /** 요일별 평균 = 그 요일 예약(취소 제외) / 기간 안 그 요일 날짜 수. 영업일 데이터가 없어 휴무일도 분모에 든다 */
    private static List<ReportResponse.WeekdayCount> byWeekday(List<ReservationStat> live, LocalDate start, LocalDate end) {
        Map<DayOfWeek, Integer> dayCounts = new HashMap<>();
        for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
            dayCounts.merge(d.getDayOfWeek(), 1, Integer::sum);
        }
        Map<DayOfWeek, Long> counts = live.stream()
            .collect(Collectors.groupingBy(r -> r.reservedAt().getDayOfWeek(), Collectors.counting()));
        List<ReportResponse.WeekdayCount> result = new ArrayList<>();
        for (DayOfWeek day : DayOfWeek.values()) {
            int daysOf = dayCounts.getOrDefault(day, 0);
            long count = counts.getOrDefault(day, 0L);
            result.add(new ReportResponse.WeekdayCount(day.name(), count, daysOf, daysOf == 0 ? null : round((double) count / daysOf)));
        }
        return result;
    }

    /** 연락 후 예약 전환: 기간 안 연락한 고객 중, 그 고객의 어느 연락이든 그 뒤 14일 안에 그 고객 차량 예약이 새로 생긴(등록 시각) 고객 */
    private ReportResponse.Contacts contacts(long shopId, LocalDate start, LocalDate end) {
        List<ContactRef> contacts = contactReader.findContactsInPeriod(shopId, start.atStartOfDay(), end.plusDays(1).atStartOfDay());
        Map<String, Long> byResult = new LinkedHashMap<>();
        RESULTS.forEach(r -> byResult.put(r, 0L));
        contacts.forEach(c -> byResult.merge(c.result(), 1L, Long::sum));
        Map<String, Double> byResultRate = new LinkedHashMap<>();
        byResult.forEach((result, count) -> byResultRate.put(result, rate(count, contacts.size())));
        Set<Long> contacted = contacts.stream().map(ContactRef::customerId).collect(Collectors.toSet());
        long converted = 0;
        long activeNotConverted = 0;
        if (!contacted.isEmpty()) {
            Map<Long, List<Long>> vehiclesByCustomer = new HashMap<>();
            customerReader.findVehicleCustomerIds(shopId).forEach((vehicleId, customerId) -> {
                if (contacted.contains(customerId)) {
                    vehiclesByCustomer.computeIfAbsent(customerId, k -> new ArrayList<>()).add(vehicleId);
                }
            });
            Set<Long> vehicleIds = vehiclesByCustomer.values().stream().flatMap(List::stream).collect(Collectors.toSet());
            Map<Long, List<ReservationStat>> byVehicle = reservationReader.findStatsByVehicleIds(shopId, vehicleIds).stream()
                .collect(Collectors.groupingBy(ReservationStat::vehicleId));
            Map<Long, List<ContactRef>> contactsByCustomer = contacts.stream().collect(Collectors.groupingBy(ContactRef::customerId));
            Set<Long> convertedIds = contacted.stream().filter(customerId -> {
                List<ReservationStat> owned = vehiclesByCustomer.getOrDefault(customerId, List.of()).stream()
                    .flatMap(v -> byVehicle.getOrDefault(v, List.of()).stream()).toList();
                return contactsByCustomer.get(customerId).stream().anyMatch(c -> owned.stream().anyMatch(r -> r.createdAt() != null
                    && r.createdAt().isAfter(c.contactedAt()) && !r.createdAt().isAfter(c.contactedAt().plusDays(CONVERSION_DAYS))));
            }).collect(Collectors.toSet());
            converted = convertedIds.size();
            // R3(제안)는 연락·예약할 수 있는 활성 고객만 센다 — 활성 고객의 활성 차량이 하나라도 있는 고객
            Set<Long> activeCustomers = customerReader.findWorkableVehicleSummaries(shopId, vehicleIds).values().stream()
                .map(VehicleSummary::customerId).collect(Collectors.toSet());
            activeNotConverted = contacted.stream().filter(id -> !convertedIds.contains(id) && activeCustomers.contains(id)).count();
        }
        return new ReportResponse.Contacts(contacts.size(), byResult, byResultRate, contacted.size(), converted,
            rate(converted, contacted.size()), activeNotConverted);
    }

    private ReportResponse.CanceledNotRebooked canceledNotRebooked(long shopId, List<ReservationStat> reservations) {
        List<ReservationStat> canceled = reservations.stream().filter(ReservationStat::canceled).toList();
        Set<Long> vehicleIds = canceled.stream().map(ReservationStat::vehicleId).collect(Collectors.toSet());
        if (vehicleIds.isEmpty()) {
            return new ReportResponse.CanceledNotRebooked(0, List.of());
        }
        Map<Long, ReservationStat> notRebooked = reservationReader.findCanceledNotRebooked(shopId, canceled,
            maintenanceReader.findVisitDates(shopId, vehicleIds));
        // 57과 같은 정의: 활성 고객의 활성 차량만(익명화·비활성은 연락·예약할 수 없음)
        Map<Long, VehicleSummary> workable = customerReader.findWorkableVehicleSummaries(shopId, notRebooked.keySet());
        List<ReportResponse.CanceledItem> matched = notRebooked.values().stream()
            .filter(r -> workable.containsKey(r.vehicleId()))
            .map(r -> {
                VehicleSummary v = workable.get(r.vehicleId());
                return new ReportResponse.CanceledItem(r.vehicleId(), v.plateNumber(), v.customerId(), v.customerName(),
                    r.reservedAt().toLocalDate());
            })
            .toList();
        return new ReportResponse.CanceledNotRebooked(matched.size(), matched.stream().limit(LIST_LIMIT).toList());
    }

    /** 담당별 배정 건수(취소 제외)·완료 건수. 소요 시간·난이도가 없어 평가하지 않는다. 많은 순 */
    private List<ReportResponse.AssigneeCount> byAssignee(long shopId, List<ReservationStat> live) {
        Map<Long, List<ReservationStat>> grouped = live.stream().collect(Collectors.groupingBy(ReservationStat::assigneeId));
        Map<Long, String> names = staffReader.findNames(shopId, grouped.keySet());
        return grouped.entrySet().stream()
            .map(e -> new ReportResponse.AssigneeCount(e.getKey(), names.getOrDefault(e.getKey(), ""), e.getValue().size(),
                e.getValue().stream().filter(r -> "COMPLETED".equals(r.status())).count()))
            .sorted(Comparator.comparingLong(ReportResponse.AssigneeCount::reservations).reversed()
                .thenComparingLong(ReportResponse.AssigneeCount::staffId))
            .toList();
    }

    /** 항목별 기록 수(기록일 기준, 방문 수 아님). 항목 순서는 13의 sortOrder */
    private List<ReportResponse.ItemCount> byItem(long shopId, LocalDate start, LocalDate end) {
        List<RecordCount> counts = maintenanceReader.countRecordsByItemAndType(shopId, start, end);
        Map<Long, ItemRef> items = itemReader.findItems(shopId, counts.stream().map(RecordCount::itemId).collect(Collectors.toSet()));
        Map<Long, Map<String, Long>> byItem = new HashMap<>();
        counts.forEach(c -> byItem.computeIfAbsent(c.itemId(), k -> {
            Map<String, Long> types = new LinkedHashMap<>();
            RECORD_TYPES.forEach(t -> types.put(t, 0L));
            return types;
        }).merge(c.type(), c.count(), Long::sum));
        return byItem.entrySet().stream()
            .map(e -> new ReportResponse.ItemCount(e.getKey(), items.containsKey(e.getKey()) ? items.get(e.getKey()).name() : "",
                e.getValue().values().stream().mapToLong(Long::longValue).sum(), e.getValue()))
            .sorted(Comparator.comparingInt((ReportResponse.ItemCount c) -> items.containsKey(c.itemId()) ? items.get(c.itemId()).sortOrder() : Integer.MAX_VALUE)
                .thenComparingLong(ReportResponse.ItemCount::itemId))
            .toList();
    }

    /** R2~R5 (계약 3장). 근거 수치를 함께 싣고, 조건이 풀리면 만들지 않는다 */
    private List<Suggestion> suggestions(long shopId, boolean sample, ReportResponse.CanceledNotRebooked canceled,
                                         ReportResponse.Contacts contacts, List<ReportResponse.WeekdayCount> byWeekday,
                                         List<ReportResponse.AssigneeCount> byAssignee, long liveTotal) {
        List<Suggestion> result = new ArrayList<>();
        if (canceled.count() > 0) {
            result.add(new Suggestion("R2", "취소 뒤 예약·방문이 확인되지 않은 차량 " + canceled.count() + "대가 있습니다. 방문 일정을 확인해 보세요.",
                Map.of("vehicles", canceled.count()), "CANCELED_LIST"));
        }
        long notConverted = contacts.activeNotConvertedCustomers();
        if (contacts.contactedCustomers() > 0 && notConverted > 0) {
            // 연락한 지 14일이 안 된 고객도 있어 「14일 안에 없었다」가 아니라 「아직 확인되지 않은」으로 쓴다
            result.add(new Suggestion("R3", "연락했지만 아직 예약이 확인되지 않은 고객 " + notConverted + "명이 있습니다.",
                Map.of("contactedCustomers", contacts.contactedCustomers(), "notConvertedCustomers", notConverted), "CONTACTED_LIST"));
        }
        if (!sample) {
            return result;
        }
        List<ReportResponse.WeekdayCount> withAverage = byWeekday.stream()
            .filter(w -> w.average() != null && w.average() > 0).toList();
        if (withAverage.size() >= 2) {
            ReportResponse.WeekdayCount max = withAverage.stream().max(Comparator.comparingDouble(ReportResponse.WeekdayCount::average)).orElseThrow();
            ReportResponse.WeekdayCount min = withAverage.stream().min(Comparator.comparingDouble(ReportResponse.WeekdayCount::average)).orElseThrow();
            if (max.average() >= min.average() * WEEKDAY_SKEW) {
                result.add(new Suggestion("R4", "최근 예약이 " + korean(max.weekday()) + "요일에 많고 " + korean(min.weekday())
                    + "요일에 적습니다(하루 평균 " + max.average() + "건 / " + min.average() + "건).",
                    Map.of("maxWeekday", max.weekday(), "maxAverage", max.average(), "minWeekday", min.weekday(), "minAverage", min.average()),
                    "CALENDAR"));
            }
        }
        if (!byAssignee.isEmpty() && staffReader.findAssignees(shopId).size() >= 2) {
            ReportResponse.AssigneeCount top = byAssignee.get(0);
            double share = (double) top.reservations() / liveTotal;
            if (share >= ASSIGNEE_SHARE) {
                result.add(new Suggestion("R5", "예약의 " + Math.round(share * 100) + "%가 " + top.name()
                    + " 담당입니다. 배정이 한 사람에게 몰려 있는지 확인해 보세요(업무 평가가 아닙니다).",
                    Map.of("staffId", top.staffId(), "reservations", top.reservations(), "total", liveTotal), "HOME"));
            }
        }
        return result;
    }

    private static String korean(String weekday) {
        return WEEKDAY_NAMES.get(DayOfWeek.valueOf(weekday));
    }

    /** 분모 0이면 null(0%가 아님). 소수 넷째 자리에서 반올림한 비율(0~1) */
    static Double rate(long numerator, long denominator) {
        return denominator == 0 ? null : Math.round((double) numerator / denominator * 10000) / 10000.0;
    }

    private static Double round(double value) {
        return Math.round(value * 100) / 100.0;
    }

    /** DB DATETIME 범위(1000-01-01 ~ 9999-12-31) 밖인가. 생략(null)은 범위 안으로 본다 */
    private static boolean outOfDbRange(LocalDate date) {
        return date != null && (date.getYear() < 1000 || date.getYear() > 9999);
    }
}
