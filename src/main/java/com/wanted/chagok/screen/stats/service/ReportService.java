package com.wanted.chagok.screen.stats.service;

import com.wanted.chagok.domain.account.api.StaffReader;
import com.wanted.chagok.domain.contact.api.ContactReader;
import com.wanted.chagok.domain.contact.api.ContactRef;
import com.wanted.chagok.domain.customer.api.CustomerReader;
import com.wanted.chagok.domain.customer.api.VehicleRef;
import com.wanted.chagok.domain.customer.api.VehicleSummary;
import com.wanted.chagok.domain.item.api.ItemReader;
import com.wanted.chagok.domain.item.api.ItemRef;
import com.wanted.chagok.domain.maintenance.api.MaintenanceReader;
import com.wanted.chagok.domain.maintenance.api.MaintenanceRecordRef;
import com.wanted.chagok.domain.maintenance.api.RecordCount;
import com.wanted.chagok.domain.reservation.api.CancellationSummary;
import com.wanted.chagok.domain.reservation.api.ReservationReader;
import com.wanted.chagok.domain.reservation.api.ReservationStat;
import com.wanted.chagok.domain.shop.api.ShopReader;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.validation.QueryDateRange;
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
 * 분모가 0이면 비율은 null. 분모 5건 미만의 「표본 적음(n건)」 표시는 화면이 각 비율의 분모로 한다(PM 결정 5장 ①).
 * PM 결정(chagok-docs#315 issuecomment-7343928641 5장 ④⑥, 7368697732 ①)대로 연락 → 예약 전환율은 산정하지 않고(예약함 비율만),
 * 제안은 사실 기반 R2(취소 후 미재예약)·R3(연락 후 미예약, 57과 같은 판정)만 만든다 — 요일·담당 쏠림 같은 문턱 판단(옛 R4·R5)은 없다.
 * 수용량 데이터가 없어 「가동률」·「예약 가능」을 계산하지 않는다. 영업시간 기준(E1 연동, {@link ReportBusinessHours})은 shop {@code api}의
 * 날짜별 그날 운영시간으로 따로 더한다 — 기존 요일·시간대 칸({@code byWeekday} 등)의 뜻은 그대로다.
 * P2-E2 1단계(chagok-backend#233, 계약 chagok-docs#335 issuecomment-7372537183): 기간 상한 366일, 직전 같은 길이 기간과의 비교({@code comparison}),
 * 차트별 요약 문장({@code summaries}, {@link ReportNarrator} — 규칙·문장 틀, 생성형 AI 없음).
 */
@Service
@Transactional(readOnly = true)
public class ReportService {

    static final int DEFAULT_DAYS = 30;
    static final int MAX_DAYS = 366;
    static final int LIST_LIMIT = 20;
    /** 「12개월 전부터 상한 없음」 조회의 끝(DB DATETIME 범위 안) */
    private static final LocalDateTime FAR_FUTURE = LocalDate.of(9999, 12, 31).atStartOfDay();
    private static final List<String> STATUSES = List.of("RESERVED", "IN_PROGRESS", "COMPLETED", "CANCELED", "NO_SHOW");
    private static final List<String> RESULTS = List.of("RESERVED", "ABSENT", "ALREADY_DONE", "CONTACTED", "WRONG_NUMBER", "REFUSED");
    private static final List<String> RECORD_TYPES = List.of("REPLACE", "INSPECT", "EXTERNAL", "DECLINE");

    private final ReservationReader reservationReader;
    private final ContactReader contactReader;
    private final CustomerReader customerReader;
    private final MaintenanceReader maintenanceReader;
    private final ItemReader itemReader;
    private final StaffReader staffReader;
    private final CustomerStatsService customerStatsService;
    private final ShopReader shopReader;
    private final Clock clock;

    public ReportService(ReservationReader reservationReader, ContactReader contactReader, CustomerReader customerReader,
                         MaintenanceReader maintenanceReader, ItemReader itemReader, StaffReader staffReader,
                         CustomerStatsService customerStatsService, ShopReader shopReader, Clock clock) {
        this.reservationReader = reservationReader;
        this.contactReader = contactReader;
        this.customerReader = customerReader;
        this.maintenanceReader = maintenanceReader;
        this.itemReader = itemReader;
        this.staffReader = staffReader;
        this.customerStatsService = customerStatsService;
        this.shopReader = shopReader;
        this.clock = clock;
    }

    /**
     * 확인 순서: DB 날짜 범위({@link QueryDateRange}, 1000-01-01 ~ 9999-12-30) 밖 400(그 쿼리) → {@code from} > {@code to} 400(from)
     * → 기간 366일 초과 400(from) → 집계.
     * 생략하면 오늘까지 30일.
     * 이전 기간 = 같은 길이의 바로 앞 기간.
     */
    // LIMIT: 기간(최대 366일)과 직전 같은 길이 기간의 예약·연락, 정비소 차량의 방문, (P2-E2 2단계) 12개월 전부터 상한 없는 예약·
    // 12개월 전(또는 기간 시작)부터 오늘까지 연락·노쇼·취소 차량의 예약 전부를 읽어 메모리에서 센다(정비소당 기록 수천 건 이하 가정).
    // 느려지면 반복 횟수를 reservation api 집계로 옮긴다(B2a countRecentNoShows와 같은 기간 규칙).
    // (P2-E3) 정비소 전체 차량의 정비 기록 전체 이력과 그 차량들의 모델·활성 여부도 매번 읽는다 — 느려지면 기간·차량 범위 조회로 좁힌다
    public ReportResponse report(long shopId, LocalDate from, LocalDate to) {
        LocalDate today = LocalDate.now(clock);
        LocalDate end = to != null ? to : today;
        LocalDate start = from != null ? from : end.minusDays(DEFAULT_DAYS - 1L);
        // DB DATETIME으로 바꿀 수 있는 범위 밖이면 쿼리 전에 400 — 아주 먼 날짜로 500이 나지 않게
        QueryDateRange.require("from", from);
        QueryDateRange.require("to", to);
        if (start.isAfter(end)) {
            throw BusinessException.invalidField("from", "시작일은 종료일보다 늦을 수 없습니다.");
        }
        // long으로 비교한다 — int로 먼저 자르면 아주 긴 기간이 감겨 366일 검사를 지나갈 수 있다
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
        // 차량·고객 맵과 방문일은 한 요청 안에서 한 번만 읽어 방문 지표(이번·직전 기간)·취소 후 미재예약·노쇼 회복·제안이 같이 쓴다
        Map<Long, Long> vehicleCustomer = customerReader.findVehicleCustomerIds(shopId);
        Map<Long, List<LocalDate>> allVisitDates = vehicleCustomer.isEmpty() ? Map.of()
            : maintenanceReader.findVisitDates(shopId, vehicleCustomer.keySet());
        VisitStats visitStats = customerStatsService.visitStats(start, end, vehicleCustomer, allVisitDates);
        ReportResponse.Visits visits = new ReportResponse.Visits(visitStats.visits(), visitStats.visitedVehicles(),
            visitStats.visitedCustomers(), visitStats.returningCustomers(), rate(visitStats.returningCustomers(), visitStats.visitedCustomers()));
        ReportResponse.Contacts contacts = contacts(shopId, start, end);
        ReportResponse.CanceledNotRebooked canceled = canceledNotRebooked(shopId, reservations, allVisitDates);
        ReportResponse.Cancellations cancellations = cancellations(shopId, reservations);
        List<ReportResponse.AssigneeCount> byAssignee = byAssignee(shopId, live);
        List<ReportResponse.ItemCount> byItem = byItem(shopId, start, end);
        List<ReportResponse.Comparison> comparison = comparison(shopId, reservationStats, previous, visits, contacts, prevStart, prevEnd, now,
            vehicleCustomer, allVisitDates);

        // ---- P2-E2 2단계: 취소·노쇼·회복 (계약 chagok-docs#335 issuecomment-7373056467) ----
        LocalDate yearAgo = today.minusMonths(ReportOutcomes.REPEAT_MONTHS);
        List<ReservationStat> lastYear = reservationReader.findStatsInPeriod(shopId, yearAgo.atStartOfDay(), FAR_FUTURE);
        List<ReservationStat> upcoming = reservationReader.findStatsInPeriod(shopId, now,
            today.plusDays(ReportOutcomes.UPCOMING_DAYS + 1L).atStartOfDay());
        List<ReservationStat> noShowList = reservations.stream().filter(ReservationStat::noShow).toList();
        List<ReservationStat> canceledWithTime = reservations.stream().filter(r -> r.canceled() && r.canceledAt() != null).toList();
        Set<Long> vehicles = new java.util.HashSet<>();
        noShowList.forEach(r -> vehicles.add(r.vehicleId()));
        canceledWithTime.forEach(r -> vehicles.add(r.vehicleId()));
        Map<Long, List<ReservationStat>> byVehicle = reservationReader.findStatsByVehicleIds(shopId, vehicles).stream()
            .collect(Collectors.groupingBy(ReservationStat::vehicleId));
        Map<Long, List<LocalDate>> visitDates = visitDatesOf(allVisitDates, vehicles);
        LocalDate contactFrom = start.isBefore(yearAgo) ? start : yearAgo;
        List<ContactRef> contactLog = contactReader.findContactsInPeriod(shopId, contactFrom.atStartOfDay(), today.plusDays(1).atStartOfDay());
        Map<Long, List<ContactRef>> contactsByCustomer = contactLog.stream().collect(Collectors.groupingBy(ContactRef::customerId));
        List<ContactRef> contactsInPeriod = contactLog.stream()
            .filter(c -> !c.contactedAt().toLocalDate().isBefore(start) && !c.contactedAt().toLocalDate().isAfter(end)).toList();

        contacts = new ReportResponse.Contacts(contacts.total(), contacts.byResult(), contacts.byResultRate(), contacts.contactedCustomers(),
            ReportOutcomes.absentFollowUp(contactsInPeriod, contactLog, today));
        cancellations = new ReportResponse.Cancellations(cancellations.withTime(), cancellations.withoutTime(), cancellations.rebookedWithin14Days(),
            cancellations.rebookedWithin14DaysRate(), cancellations.leadTime(),
            ReportOutcomes.recovery(canceledWithTime, r -> r.canceledAt().toLocalDate(), ReportOutcomes.VISIT_DAYS, today,
                r -> ReportOutcomes.visitedWithin(r.canceledAt().toLocalDate(), visitDates.getOrDefault(r.vehicleId(), List.of()),
                    ReportOutcomes.VISIT_DAYS)),
            ReportOutcomes.repeatVehicles(lastYear, ReservationStat::canceled).size());
        Set<Long> repeatNoShow = ReportOutcomes.repeatVehicles(lastYear, ReservationStat::noShow);
        List<ReservationStat> notRecovered = ReportOutcomes.notRecovered(noShowList, byVehicle, visitDates, vehicleCustomer, contactsByCustomer,
            ReportOutcomes.notContactable(contactLog.stream().filter(c -> !c.contactedAt().toLocalDate().isBefore(yearAgo)).toList()), today);
        Map<Long, VehicleSummary> workable = customerReader.findWorkableVehicleSummaries(shopId,
            notRecovered.stream().map(ReservationStat::vehicleId).collect(Collectors.toSet()));
        List<ReportResponse.NoShowItem> notRecoveredItems = notRecovered.stream().filter(r -> workable.containsKey(r.vehicleId()))
            .map(r -> {
                VehicleSummary v = workable.get(r.vehicleId());
                return new ReportResponse.NoShowItem(r.vehicleId(), v.plateNumber(), v.customerId(), v.customerName(), r.reservedAt().toLocalDate());
            }).toList();
        ReportResponse.NoShows noShows = new ReportResponse.NoShows(noShowList.size(), ReportOutcomes.firstVisitPlanned(noShowList, visitDates),
            repeatNoShow.size(),
            ReportOutcomes.recovery(noShowList, r -> r.reservedAt().toLocalDate(), ReportOutcomes.CONTACT_DAYS, today,
                r -> vehicleCustomer.containsKey(r.vehicleId()) && ReportOutcomes.contactedWithin(r.reservedAt(),
                    contactsByCustomer.getOrDefault(vehicleCustomer.get(r.vehicleId()), List.of()), ReportOutcomes.CONTACT_DAYS)),
            ReportOutcomes.recovery(noShowList, r -> r.reservedAt().toLocalDate(), ReportOutcomes.REBOOK_DAYS, today,
                r -> ReportOutcomes.rebookedWithin(r, r.reservedAt(), byVehicle.getOrDefault(r.vehicleId(), List.of()), ReportOutcomes.REBOOK_DAYS)),
            ReportOutcomes.recovery(noShowList, r -> r.reservedAt().toLocalDate(), ReportOutcomes.VISIT_DAYS, today,
                r -> ReportOutcomes.visitedWithin(r.reservedAt().toLocalDate(), visitDates.getOrDefault(r.vehicleId(), List.of()),
                    ReportOutcomes.VISIT_DAYS)),
            ReportOutcomes.slotReused(noShowList, reservations),
            new ReportResponse.NoShowNotRecovered(notRecoveredItems.size(), notRecoveredItems.stream().limit(LIST_LIMIT).toList()));
        List<ReportResponse.OutcomeCell> outcomeCells = ReportOutcomes.outcomeCells(reservations);

        List<Suggestion> suggestions = new ArrayList<>(suggestions(shopId, canceled, vehicleCustomer));
        ReportOutcomes.r6(notRecoveredItems.size()).ifPresent(suggestions::add);
        ReportOutcomes.r7(upcoming, repeatNoShow).ifPresent(suggestions::add);
        ReportOutcomes.r8(outcomeCells).ifPresent(suggestions::add);
        CancellationSummary prevCancel = reservationReader.summarizeCancellations(shopId, previous);
        if (prevCancel != null) {
            ReportOutcomes.r9(cancellations.withTime(), cancellations.leadTime(), prevCancel.withTime(), prevCancel.leadTime())
                .ifPresent(suggestions::add);
        }
        ReportOutcomes.r13(upcoming, staffReader.findNames(shopId, upcoming.stream().map(ReservationStat::assigneeId).collect(Collectors.toSet())))
            .ifPresent(suggestions::add);
        // ---- P2-E2 3단계: 취소 사유(#28·R10)·연락 → 예약 연결(#37·#38) ----
        ReportResponse.CancelReasons cancelReasons = ReportOutcomes.cancelReasons(reservations);
        ReportOutcomes.r10(cancelReasons).ifPresent(suggestions::add);
        List<Long> reservedContactIds = contactReader.findReservedContactIds(shopId, start.atStartOfDay(), end.plusDays(1).atStartOfDay());
        ReportResponse.ContactReservations contactReservations = ReportOutcomes.contactReservations(reservedContactIds.size(),
            reservationReader.findStatsByContactLogIds(shopId, reservedContactIds));
        suggestions = ReportOutcomes.ordered(suggestions);

        // ---- P2-E3: 정비·담당·차량 (계약 chagok-docs#335 issuecomment-7381693062) — 재점검 판정은 cycle 한 곳이라 여기서 하지 않는다 ----
        List<MaintenanceRecordRef> allRecords = vehicleCustomer.isEmpty() ? List.of()
            : maintenanceReader.findRecordsByVehicle(shopId, vehicleCustomer.keySet()).values().stream().flatMap(List::stream).toList();
        Set<Long> recordVehicles = ReportMaintenance.vehicleIds(allRecords);
        Map<Long, VehicleRef> vehicleRefs = customerReader.findVehicleRefs(shopId, recordVehicles);
        Map<Long, VehicleSummary> workableRecordVehicles = customerReader.findWorkableVehicleSummaries(shopId, recordVehicles);
        Map<Long, String> itemNames = new java.util.HashMap<>();
        itemReader.findItems(shopId, allRecords.stream().map(MaintenanceRecordRef::itemId).collect(Collectors.toSet()))
            .forEach((id, item) -> itemNames.put(id, item.name()));
        List<ReportMaintenance.Repeat> repeats = ReportMaintenance.repeats(allRecords, start, end);
        ReportResponse.Maintenance maintenance = new ReportResponse.Maintenance(
            ReportMaintenance.byType(maintenanceReader.countRecordsByItemAndType(shopId, start, end)),
            ReportMaintenance.byType(maintenanceReader.countRecordsByItemAndType(shopId, prevStart, prevEnd)),
            new ReportResponse.RepeatReplacements(repeats.size(), ReportMaintenance.distinctVehicles(repeats),
                ReportMaintenance.repeatItems(repeats, workableRecordVehicles, itemNames, LIST_LIMIT)),
            ReportMaintenance.declineFollowUp(allRecords, start, end, today));
        // byAssignee(배정·완료, 1단계 응답 하위 호환)와 같은 집합을 상태별·날짜별로 더 나눈 것 — 둘 다 둔다
        List<ReportResponse.AssigneeLoad> assigneeLoads = ReportMaintenance.assigneeLoads(reservations,
            staffReader.findNames(shopId, reservations.stream().map(ReservationStat::assigneeId).collect(Collectors.toSet())));
        ReportResponse.Vehicles vehicleStats = ReportMaintenance.vehicles(allRecords, start, end, vehicleRefs, itemNames,
            ReportMaintenance.top(allRecords, workableRecordVehicles, vehicleRefs));

        // ---- E1 연동: 영업시간 기준 (chagok-backend#233) — 날짜마다 그날 적용된 운영시간으로 판정, 기존 칸은 그대로 ----
        ReportResponse.BusinessHours businessHours = ReportBusinessHours.of(shopReader.findHoursHistory(shopId, start, end), live, start, end);

        ReportResponse base = new ReportResponse(new ReportResponse.Period(start, end, days), new ReportResponse.Period(prevStart, prevEnd, days),
            reservationStats, byDay, byWeekday, byHour, byWeekdayHour, visits, contacts, canceled, cancellations, byAssignee, byItem, suggestions,
            end.equals(today), comparison, List.of(), outcomeCells, noShows, maintenance, assigneeLoads, vehicleStats, cancelReasons,
            contactReservations, businessHours);
        return new ReportResponse(base.period(), base.previousPeriod(), reservationStats, byDay, byWeekday, byHour, byWeekdayHour, visits, contacts,
            canceled, cancellations, byAssignee, byItem, suggestions, base.includesToday(), comparison, ReportNarrator.summarize(base),
            outcomeCells, noShows, maintenance, assigneeLoads, vehicleStats, cancelReasons, contactReservations, businessHours);
    }

    /**
     * 직전 같은 길이 기간과의 비교 (P2-E2 1단계). 비율의 분모는 이번 응답과 같은 정의(취소율 = 전체, 노쇼율 = 지난 예약 중 취소 아닌 것,
     * 재방문 비율 = 방문 고객, 「예약함」 비율 = 연락 기록 — 전환율 아님). 노쇼율 분모는 두 기간 모두 지금 기준 시각이 지난 취소 아닌 예약
     * (미래 기간을 고르면 직전 기간에도 아직 오지 않은 예약이 섞일 수 있어서 — 계약 점검 ❓, chagok-docs#335).
     */
    private List<ReportResponse.Comparison> comparison(long shopId, ReportResponse.Reservations cur, List<ReservationStat> previous,
                                                      ReportResponse.Visits visits, ReportResponse.Contacts contacts,
                                                      LocalDate prevStart, LocalDate prevEnd, LocalDateTime now,
                                                      Map<Long, Long> vehicleCustomer, Map<Long, List<LocalDate>> allVisitDates) {
        long prevPast = previous.stream().filter(r -> !r.canceled() && r.reservedAt().isBefore(now)).count();
        long prevNoShow = previous.stream().filter(r -> "NO_SHOW".equals(r.status())).count();
        VisitStats prevVisits = customerStatsService.visitStats(prevStart, prevEnd, vehicleCustomer, allVisitDates);
        ReportResponse.Contacts prevContacts = contacts(shopId, prevStart, prevEnd);
        long prevReserved = prevContacts.byResult().getOrDefault("RESERVED", 0L);
        return List.of(
            ReportNarrator.compareCount("RESERVATIONS", cur.total(), cur.previousTotal()),
            ReportNarrator.compareRate("CANCEL_RATE", cur.cancelRate(), cur.total(), rate(cur.previousCanceled(), cur.previousTotal()), cur.previousTotal()),
            ReportNarrator.compareRate("NO_SHOW_RATE", cur.noShowRate(), cur.pastReservations(), rate(prevNoShow, prevPast), prevPast),
            ReportNarrator.compareCount("VISITS", visits.visits(), prevVisits.visits()),
            ReportNarrator.compareRate("RETURNING_RATE", visits.returningRate(), visits.visitedCustomers(),
                rate(prevVisits.returningCustomers(), prevVisits.visitedCustomers()), prevVisits.visitedCustomers()),
            ReportNarrator.compareCount("CONTACTS", contacts.total(), prevContacts.total()),
            ReportNarrator.compareRate("RESERVED_RESULT_RATE", contacts.byResultRate().get("RESERVED"), contacts.total(),
                rate(prevReserved, prevContacts.total()), prevContacts.total()));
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
            past, previous.size(), previousCanceled, total - previous.size());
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

    /** 요일별 평균 = 그 요일 예약(취소 제외) / 기간 안 그 요일 날짜 수. 휴무일도 분모에 든다(영업일 기준은 {@code businessHours.byWeekday}) */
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

    /** 기간 안 연락 결과별 건수·비율과 연락한 고객 수. 연락 → 예약 전환율은 산정하지 않는다(PM 결정 5장 ④ — 예약함 비율 {@code byResultRate.RESERVED}만) */
    private ReportResponse.Contacts contacts(long shopId, LocalDate start, LocalDate end) {
        List<ContactRef> contacts = contactReader.findContactsInPeriod(shopId, start.atStartOfDay(), end.plusDays(1).atStartOfDay());
        Map<String, Long> byResult = new LinkedHashMap<>();
        RESULTS.forEach(r -> byResult.put(r, 0L));
        contacts.forEach(c -> byResult.merge(c.result(), 1L, Long::sum));
        Map<String, Double> byResultRate = new LinkedHashMap<>();
        byResult.forEach((result, count) -> byResultRate.put(result, rate(count, contacts.size())));
        long contacted = contacts.stream().map(ContactRef::customerId).distinct().count();
        return new ReportResponse.Contacts(contacts.size(), byResult, byResultRate, contacted, null); // 부재 후 재연락은 report()에서 채운다
    }

    /**
     * 제안 R3의 고객 수 = 57 {@code CONTACTED_NO_RESERVATION} 건수(PM #315 ③). 57과 같은 두 판정(contact {@code findRecentNoReservationCandidates},
     * reservation {@code findKeysBookedSince})과 같은 활성 고객 조건을 같은 순서로 쓴다. 그래서 기간 선택과 무관하게 오늘 기준 최근 30일이다.
     */
    private long contactedNoReservationCustomers(long shopId, Map<Long, Long> vehicleCustomer) {
        List<ContactRef> candidates = contactReader.findRecentNoReservationCandidates(shopId);
        if (candidates.isEmpty()) {
            return 0;
        }
        Map<Long, LocalDateTime> contactedAt = new HashMap<>();
        candidates.forEach(c -> contactedAt.put(c.customerId(), c.contactedAt()));
        Map<Long, List<Long>> vehiclesByCustomer = new HashMap<>();
        vehicleCustomer.forEach((vehicleId, customerId) -> {
            if (contactedAt.containsKey(customerId)) {
                vehiclesByCustomer.computeIfAbsent(customerId, k -> new ArrayList<>()).add(vehicleId);
            }
        });
        Set<Long> vehicleIds = vehiclesByCustomer.values().stream().flatMap(List::stream).collect(Collectors.toSet());
        Set<Long> workableCustomers = customerReader.findWorkableVehicleSummaries(shopId, vehicleIds).values().stream()
            .map(VehicleSummary::customerId).collect(Collectors.toSet());
        Set<Long> booked = reservationReader.findKeysBookedSince(shopId, contactedAt, vehiclesByCustomer);
        return contactedAt.keySet().stream().filter(id -> workableCustomers.contains(id) && !booked.contains(id)).count();
    }

    private ReportResponse.CanceledNotRebooked canceledNotRebooked(long shopId, List<ReservationStat> reservations,
                                                                  Map<Long, List<LocalDate>> allVisitDates) {
        List<ReservationStat> canceled = reservations.stream().filter(ReservationStat::canceled).toList();
        Set<Long> vehicleIds = canceled.stream().map(ReservationStat::vehicleId).collect(Collectors.toSet());
        if (vehicleIds.isEmpty()) {
            return new ReportResponse.CanceledNotRebooked(0, List.of());
        }
        Map<Long, ReservationStat> notRebooked = reservationReader.findCanceledNotRebooked(shopId, canceled,
            visitDatesOf(allVisitDates, vehicleIds));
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

    /** 취소 시각(㉑) 기준 지표 — 판정은 reservation {@code summarizeCancellations} 한 곳, 여기서는 비율만 더한다 */
    private ReportResponse.Cancellations cancellations(long shopId, List<ReservationStat> reservations) {
        CancellationSummary s = reservationReader.summarizeCancellations(shopId, reservations);
        return new ReportResponse.Cancellations(s.withTime(), s.withoutTime(), s.rebookedWithin14Days(),
            rate(s.rebookedWithin14Days(), s.withTime()), s.leadTime(), null, 0); // 방문 회복·반복은 report()에서 채운다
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

    /**
     * 사실 기반 제안 R2·R3만 (PM 결정 5장 ⑥, #315 ①). 근거 수치를 함께 싣고, 조건이 풀리면 만들지 않는다.
     * R2 = 기간 안 취소 후 미재예약 차량, R3 = 57 「연락 후 미예약」 고객(오늘 기준 최근 30일, 57 목록 건수와 같다).
     */
    /** 이미 읽어 둔 전체 방문일에서 그 차량들 몫만 고른다(없는 차량도 키는 있고 값은 빈 목록 — {@code findVisitDates}와 같은 모양). */
    private static Map<Long, List<LocalDate>> visitDatesOf(Map<Long, List<LocalDate>> all, java.util.Collection<Long> vehicleIds) {
        Map<Long, List<LocalDate>> picked = new HashMap<>();
        vehicleIds.forEach(id -> picked.put(id, all.getOrDefault(id, List.of())));
        return picked;
    }

    private List<Suggestion> suggestions(long shopId, ReportResponse.CanceledNotRebooked canceled, Map<Long, Long> vehicleCustomer) {
        List<Suggestion> result = new ArrayList<>();
        if (canceled.count() > 0) {
            result.add(new Suggestion("R2", "취소 뒤 예약·방문이 확인되지 않은 차량 " + canceled.count() + "대가 있습니다. 방문 일정을 확인해 보세요.",
                Map.of("vehicles", canceled.count()), "CANCELED_LIST"));
        }
        long notBooked = contactedNoReservationCustomers(shopId, vehicleCustomer);
        if (notBooked > 0) {
            result.add(new Suggestion("R3", "최근 30일 안 마지막 연락이 부재·연락함인데 그 뒤 예약이 확인되지 않은 고객 " + notBooked + "명이 있습니다.",
                Map.of("customers", notBooked), "CONTACTED_LIST"));
        }
        return result;
    }

    /** 분모 0이면 null(0%가 아님). 소수 넷째 자리에서 반올림한 비율(0~1) */
    static Double rate(long numerator, long denominator) {
        return denominator == 0 ? null : Math.round((double) numerator / denominator * 10000) / 10000.0;
    }

    private static Double round(double value) {
        return Math.round(value * 100) / 100.0;
    }
}
