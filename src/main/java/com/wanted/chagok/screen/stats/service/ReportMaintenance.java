package com.wanted.chagok.screen.stats.service;

import com.wanted.chagok.domain.customer.api.VehicleRef;
import com.wanted.chagok.domain.customer.api.VehicleSummary;
import com.wanted.chagok.domain.maintenance.api.MaintenanceRecordRef;
import com.wanted.chagok.domain.maintenance.api.RecordCount;
import com.wanted.chagok.domain.reservation.api.ReservationStat;
import com.wanted.chagok.screen.stats.dto.ReportResponse;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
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
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * API 58 정비·담당·차량 분석 (P2-E3, 계약 chagok-docs#335 issuecomment-7381693062, 확정값 7372422712). DB를 읽지 않는 순수 함수만 —
 * 읽기는 {@link ReportService}가 도메인 {@code api}로 한다. 정비 사례일 뿐 제조사 권장 주기·고장 진단·업무 평가가 아니다.
 * 재점검 예정·경과는 여기서 계산하지 않는다(판정은 cycle 한 곳).
 */
final class ReportMaintenance {

    static final int REPEAT_DAYS = 180;
    static final int DECLINE_FOLLOW_UP_DAYS = 90;
    static final int YEAR_BAND = 5;
    static final int MILEAGE_BAND = 50_000;
    static final int MODEL_LIMIT = 10;
    static final int TOP_LIMIT = 10;
    static final String MAKER_FUEL_NOT_AVAILABLE = "NOT_AVAILABLE";
    private static final List<String> RECORD_TYPES = List.of("REPLACE", "INSPECT", "EXTERNAL", "DECLINE");

    private ReportMaintenance() {
    }

    /** 구분 4개 모두(0 포함) */
    static Map<String, Long> byType(List<RecordCount> counts) {
        Map<String, Long> result = new LinkedHashMap<>();
        RECORD_TYPES.forEach(t -> result.put(t, 0L));
        counts.forEach(c -> result.merge(c.type(), c.count(), Long::sum));
        return result;
    }

    private static boolean inPeriod(LocalDate d, LocalDate start, LocalDate end) {
        return !d.isBefore(start) && !d.isAfter(end);
    }

    private static String key(MaintenanceRecordRef r) {
        return r.vehicleId() + ":" + r.itemId();
    }

    /** 반복 교체 한 건 = 기간 안 교체와 그 직전 교체 날짜 */
    record Repeat(MaintenanceRecordRef record, LocalDate previousDate) {
    }

    /** #41 기간 안 교체 중 같은 차량·항목의 바로 앞 교체가 1~180일 앞인 것(같은 날 두 번은 반복이 아님), 최근 순 */
    static List<Repeat> repeats(List<MaintenanceRecordRef> all, LocalDate start, LocalDate end) {
        Map<String, List<MaintenanceRecordRef>> replaces = all.stream().filter(r -> "REPLACE".equals(r.type()))
            .collect(Collectors.groupingBy(ReportMaintenance::key));
        List<Repeat> result = new ArrayList<>();
        for (List<MaintenanceRecordRef> list : replaces.values()) {
            List<MaintenanceRecordRef> sorted = list.stream().sorted(Comparator.comparing(MaintenanceRecordRef::date)
                .thenComparing(MaintenanceRecordRef::recordId)).toList();
            for (int i = 1; i < sorted.size(); i++) {
                MaintenanceRecordRef cur = sorted.get(i);
                LocalDate prev = null;
                for (int j = i - 1; j >= 0; j--) {
                    if (sorted.get(j).date().isBefore(cur.date())) {
                        prev = sorted.get(j).date();
                        break;
                    }
                }
                if (prev != null && inPeriod(cur.date(), start, end) && ChronoUnit.DAYS.between(prev, cur.date()) <= REPEAT_DAYS) {
                    result.add(new Repeat(cur, prev));
                }
            }
        }
        result.sort(Comparator.comparing((Repeat r) -> r.record().date()).reversed().thenComparingLong(r -> r.record().recordId()));
        return result;
    }

    /** #42 기간 안 거절 → 90일 안 같은 차량·항목 교체. 관찰(거절 날짜 + 90일이 오늘 전) 끝난 것만 분모 */
    static ReportResponse.Recovery declineFollowUp(List<MaintenanceRecordRef> all, LocalDate start, LocalDate end, LocalDate today) {
        Map<String, List<LocalDate>> replaceDates = all.stream().filter(r -> "REPLACE".equals(r.type()))
            .collect(Collectors.groupingBy(ReportMaintenance::key, Collectors.mapping(MaintenanceRecordRef::date, Collectors.toList())));
        List<MaintenanceRecordRef> declines = all.stream().filter(r -> "DECLINE".equals(r.type()) && inPeriod(r.date(), start, end)).toList();
        return ReportOutcomes.recovery(declines, MaintenanceRecordRef::date, DECLINE_FOLLOW_UP_DAYS, today,
            d -> replaceDates.getOrDefault(key(d), List.of()).stream().anyMatch(x -> ReportOutcomes.within(d.date(), x, DECLINE_FOLLOW_UP_DAYS)));
    }

    /** #43 담당별 예약 부하(취소 제외), 많은 순 → staffId */
    static List<ReportResponse.AssigneeLoad> assigneeLoads(List<ReservationStat> reservations, Map<Long, String> names) {
        Map<Long, List<ReservationStat>> byAssignee = reservations.stream().filter(r -> !r.canceled())
            .collect(Collectors.groupingBy(ReservationStat::assigneeId));
        List<ReportResponse.AssigneeLoad> result = new ArrayList<>();
        byAssignee.forEach((staffId, list) -> {
            Map<String, Long> byWeekday = new LinkedHashMap<>();
            for (DayOfWeek d : DayOfWeek.values()) {
                byWeekday.put(d.name(), 0L);
            }
            list.forEach(r -> byWeekday.merge(r.reservedAt().getDayOfWeek().name(), 1L, Long::sum));
            Map<LocalDate, Long> byDate = list.stream().collect(Collectors.groupingBy(r -> r.reservedAt().toLocalDate(), TreeMap::new,
                Collectors.counting()));
            Map.Entry<LocalDate, Long> peak = null;
            for (Map.Entry<LocalDate, Long> e : byDate.entrySet()) {
                if (peak == null || e.getValue() > peak.getValue()) {
                    peak = e;
                }
            }
            result.add(new ReportResponse.AssigneeLoad(staffId, names.getOrDefault(staffId, ""), count(list, "RESERVED"), count(list, "IN_PROGRESS"),
                count(list, "COMPLETED"), count(list, "NO_SHOW"), peak == null ? null : peak.getKey(), peak == null ? 0 : peak.getValue(), byWeekday));
        });
        result.sort(Comparator.comparingLong((ReportResponse.AssigneeLoad a) -> a.reserved() + a.inProgress() + a.completed() + a.noShow())
            .reversed().thenComparingLong(ReportResponse.AssigneeLoad::staffId));
        return result;
    }

    private static long count(List<ReservationStat> list, String status) {
        return list.stream().filter(r -> status.equals(r.status())).count();
    }

    /** 방문 = 외부만 있는 날을 뺀 (차량, 날짜) */
    private static Set<String> visitKeys(List<MaintenanceRecordRef> records) {
        return records.stream().filter(r -> !"EXTERNAL".equals(r.type())).map(r -> r.vehicleId() + ":" + r.date()).collect(Collectors.toSet());
    }

    /** #44·#45 차종·구간 — 기간 안 기록만. 모델명은 입력 그대로(빈 값 = null) */
    static ReportResponse.Vehicles vehicles(List<MaintenanceRecordRef> all, LocalDate start, LocalDate end, Map<Long, VehicleRef> refs,
                                            Map<Long, String> itemNames, List<ReportResponse.TopVehicle> top) {
        List<MaintenanceRecordRef> period = all.stream().filter(r -> inPeriod(r.date(), start, end)).toList();
        Map<String, List<MaintenanceRecordRef>> byModel = new HashMap<>();
        period.forEach(r -> byModel.computeIfAbsent(model(refs.get(r.vehicleId())), k -> new ArrayList<>()).add(r));
        List<ReportResponse.ModelCount> models = byModel.entrySet().stream()
            .map(e -> new ReportResponse.ModelCount(e.getKey(), e.getValue().stream().map(MaintenanceRecordRef::vehicleId).distinct().count(),
                visitKeys(e.getValue()).size(), e.getValue().size()))
            .sorted(Comparator.comparingLong(ReportResponse.ModelCount::visits).reversed()
                .thenComparing(ReportResponse.ModelCount::model, Comparator.nullsLast(Comparator.naturalOrder())))
            .toList();
        long otherVisits = models.stream().skip(MODEL_LIMIT).mapToLong(ReportResponse.ModelCount::visits).sum();

        List<MaintenanceRecordRef> replaces = period.stream().filter(r -> "REPLACE".equals(r.type())).toList();
        Function<MaintenanceRecordRef, Integer> year = r -> refs.containsKey(r.vehicleId()) ? refs.get(r.vehicleId()).modelYear() : null;
        BandResult years = bands(replaces, year, YEAR_BAND, itemNames);
        BandResult mileages = bands(replaces, MaintenanceRecordRef::mileage, MILEAGE_BAND, itemNames);
        return new ReportResponse.Vehicles(models.stream().limit(MODEL_LIMIT).toList(), otherVisits, years.shown(), years.hidden(), years.unknown(),
            mileages.shown(), mileages.hidden(), mileages.unknown(), top, MAKER_FUEL_NOT_AVAILABLE);
    }

    private static String model(VehicleRef ref) {
        return ref == null || ref.model() == null || ref.model().isBlank() ? null : ref.model().trim();
    }

    record BandResult(List<ReportResponse.Band> shown, long hidden, long unknown) {
    }

    /** 구간 [from, from + width − 1]. 교체 5건 미만 구간은 숨김, 값 없음은 unknown */
    static BandResult bands(List<MaintenanceRecordRef> replaces, Function<MaintenanceRecordRef, Integer> value, int width,
                            Map<Long, String> itemNames) {
        Map<Integer, List<MaintenanceRecordRef>> grouped = new TreeMap<>();
        long unknown = 0;
        for (MaintenanceRecordRef r : replaces) {
            Integer v = value.apply(r);
            if (v == null) {
                unknown++;
            } else {
                grouped.computeIfAbsent(v - Math.floorMod(v, width), k -> new ArrayList<>()).add(r);
            }
        }
        List<ReportResponse.Band> shown = new ArrayList<>();
        long hidden = 0;
        for (Map.Entry<Integer, List<MaintenanceRecordRef>> e : grouped.entrySet()) {
            if (e.getValue().size() < ReportNarrator.MIN_BASE) {
                hidden++;
                continue;
            }
            List<ReportResponse.BandItem> items = e.getValue().stream()
                .collect(Collectors.groupingBy(MaintenanceRecordRef::itemId, Collectors.counting())).entrySet().stream()
                .map(i -> new ReportResponse.BandItem(i.getKey(), itemNames.getOrDefault(i.getKey(), ""), i.getValue()))
                .sorted(Comparator.comparingLong(ReportResponse.BandItem::count).reversed().thenComparingLong(ReportResponse.BandItem::itemId))
                .toList();
            shown.add(new ReportResponse.Band(e.getKey(), e.getKey() + width - 1, e.getValue().size(), items));
        }
        return new BandResult(shown, hidden, unknown);
    }

    /** #46 전체 기간 누적 방문 많은 차량(활성 고객의 활성 차량만 — workable), 방문 → 최근 방문 → id 순 최대 10 */
    static List<ReportResponse.TopVehicle> top(List<MaintenanceRecordRef> all, Map<Long, VehicleSummary> workable, Map<Long, VehicleRef> refs) {
        Map<Long, List<MaintenanceRecordRef>> byVehicle = all.stream().collect(Collectors.groupingBy(MaintenanceRecordRef::vehicleId));
        return byVehicle.entrySet().stream().filter(e -> workable.containsKey(e.getKey()))
            .map(e -> {
                List<LocalDate> visitDates = e.getValue().stream().filter(r -> !"EXTERNAL".equals(r.type())).map(MaintenanceRecordRef::date)
                    .distinct().toList();
                LocalDate last = visitDates.stream().max(Comparator.naturalOrder()).orElse(null);
                return new ReportResponse.TopVehicle(e.getKey(), workable.get(e.getKey()).plateNumber(), model(refs.get(e.getKey())),
                    visitDates.size(), e.getValue().size(), last);
            })
            .filter(t -> t.visits() > 0)
            .sorted(Comparator.comparingLong(ReportResponse.TopVehicle::visits).reversed()
                .thenComparing(ReportResponse.TopVehicle::lastVisit, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparingLong(ReportResponse.TopVehicle::vehicleId))
            .limit(TOP_LIMIT)
            .toList();
    }

    /** 차량 id 모음(반복 교체 목록·누적 상위 후보) */
    static Set<Long> vehicleIds(List<MaintenanceRecordRef> all) {
        Set<Long> ids = new HashSet<>();
        all.forEach(r -> ids.add(r.vehicleId()));
        return ids;
    }

    static List<ReportResponse.RepeatItem> repeatItems(List<Repeat> repeats, Map<Long, VehicleSummary> workable, Map<Long, String> itemNames,
                                                       int limit) {
        return repeats.stream().filter(r -> workable.containsKey(r.record().vehicleId()))
            .map(r -> new ReportResponse.RepeatItem(r.record().vehicleId(), workable.get(r.record().vehicleId()).plateNumber(),
                itemNames.getOrDefault(r.record().itemId(), ""), r.previousDate(), r.record().date()))
            .limit(limit)
            .toList();
    }

    static long distinctVehicles(List<Repeat> repeats) {
        return repeats.stream().map(r -> r.record().vehicleId()).filter(Objects::nonNull).distinct().count();
    }
}
