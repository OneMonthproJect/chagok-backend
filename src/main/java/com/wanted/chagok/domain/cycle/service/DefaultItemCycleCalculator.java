package com.wanted.chagok.domain.cycle.service;

import com.wanted.chagok.domain.cycle.api.BaseRecord;
import com.wanted.chagok.domain.cycle.api.CycleNote;
import com.wanted.chagok.domain.cycle.api.CycleNoteRecord;
import com.wanted.chagok.domain.cycle.api.CycleNotes;
import com.wanted.chagok.domain.cycle.api.CycleRecord;
import com.wanted.chagok.domain.cycle.api.CycleRule;
import com.wanted.chagok.domain.cycle.api.DueReason;
import com.wanted.chagok.domain.cycle.api.ItemCycleCalculator;
import com.wanted.chagok.domain.cycle.api.ItemCycleResult;
import com.wanted.chagok.domain.cycle.api.ItemStatus;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.ToLongFunction;

/**
 * 항목 상태 계산 본체 (04 F-CYC-01). 상태 판정은 이 클래스 한 곳에서만 한다 (CONVENTIONS 4장).
 *
 * <p>Spring·JPA·다른 도메인을 쓰지 않는 순수 계산이다. 현재 시각을 읽지 않고 {@code today}를 인자로 받는다.
 */
public class DefaultItemCycleCalculator implements ItemCycleCalculator {

    /** 임박 기준: 오늘 + 1개월 ≥ 다음 정비일 (04 F-CYC-01, D-08 달력상 1개월). 바꾸려면 이 상수와 T 테스트만 고친다 (CONVENTIONS 9장). */
    static final int IMMINENT_MONTHS = 1;

    /**
     * "더 최근" 순서의 단일 정의: 날짜가 늦은 것, 같은 날이면 나중에 저장한 것({@code createdAt}), 그래도 같으면 {@code id}가
     * 큰 것 (07 3.7). 상태 계산의 기준 기록 선택과 표시 판정의 가장 최근 기록 선택이 같은 순서를 쓰도록 한 곳에만 둔다.
     */
    private static <T> Comparator<T> recency(
            Function<T, LocalDate> date, Function<T, LocalDateTime> createdAt, ToLongFunction<T> id) {
        return Comparator.comparing(date).thenComparing(createdAt).thenComparingLong(id);
    }

    private static final Comparator<CycleRecord> LATEST_FIRST_ORDER =
            recency(CycleRecord::date, CycleRecord::createdAt, CycleRecord::id);

    private static final Comparator<CycleNoteRecord> NOTE_LATEST_FIRST_ORDER =
            recency(CycleNoteRecord::date, CycleNoteRecord::createdAt, CycleNoteRecord::id);

    @Override
    public ItemCycleResult calculate(CycleRule rule, List<CycleRecord> records, LocalDate today, Integer visitMileage) {
        return calculate(rule, records, today, visitMileage, List.of());
    }

    @Override
    public ItemCycleResult calculate(CycleRule rule, List<CycleRecord> records, LocalDate today, Integer visitMileage,
                                     List<CycleRecord> vehicleRecords) {
        Objects.requireNonNull(rule, "rule");
        Objects.requireNonNull(records, "records");
        Objects.requireNonNull(today, "today");
        Objects.requireNonNull(vehicleRecords, "vehicleRecords");

        // 근거: 04 §6 F-CYC-01 "기준 기록" — 교체·외부 중 가장 늦은 것. 점검·거절은 기준이 아님
        Optional<CycleRecord> base = records.stream()
                .filter(CycleRecord::resetsCycle)
                .max(LATEST_FIRST_ORDER);
        if (base.isEmpty()) {
            return new ItemCycleResult(ItemStatus.UNKNOWN, null, null, null, null);
        }

        CycleRecord baseRecord = base.get();
        // 근거: 04 §6 "다음 정비일" — 달력 기준 plusMonths, 말일은 그 달 말일로 (T6·T7)
        LocalDate dateBasedDue = baseRecord.date().plusMonths(rule.cycleMonths());
        // 근거: 04 F-CYC-03 — 다음 정비일 = 기간 기준과 km 기준 도달 예상일 중 먼저 오는 날. 기록이 부족하면 기간 기준 그대로 (T17~T19)
        LocalDate nextDueDate = estimatedKmDueDate(rule.cycleKm(), baseRecord.date(), dateBasedDue, vehicleRecords)
                .orElse(dateBasedDue);
        // km 판정 생략: 기준 기록에 주행거리가 없으면 다음 km도 없다 (T10)
        // 합이 INT 범위를 넘으면 방문 주행거리(INT)가 닿을 수 없으므로 km 기준은 없다(null). int 덧셈이 넘쳐 음수가 되면 늘 도래가 된다 (#275)
        Integer nextDueMileage = nextDueMileage(baseRecord.mileage(), rule.cycleKm());

        // 근거: 04 §6 "도래" — 오늘 ≥ 다음 정비일 (경계 포함, T5)
        boolean dueByDate = !today.isBefore(nextDueDate);
        // 근거: 04 §6 "도래" — 방문 주행거리 ≥ 기준 km + 주기 km (경계 포함, D-09, T8). 입력이 없거나 기준 km가 없으면 생략 (T10·T11)
        boolean dueByKm = visitMileage != null && nextDueMileage != null && visitMileage >= nextDueMileage;

        ItemStatus status;
        DueReason dueReason = null;
        if (dueByDate || dueByKm) {
            status = ItemStatus.DUE;
            dueReason = dueByDate ? DueReason.DATE : DueReason.KM; // 둘 다면 DATE (08 10번)
        } else if (!today.plusMonths(IMMINENT_MONTHS).isBefore(nextDueDate)) {
            status = ItemStatus.SOON; // 근거: 04 §6 "임박" (경계 포함, T3·T4). km 판정은 도래만 만든다
        } else {
            status = ItemStatus.AHEAD;
        }

        return new ItemCycleResult(
                status,
                dueReason,
                new BaseRecord(baseRecord.date(), baseRecord.mileage(), baseRecord.type()),
                nextDueDate,
                nextDueMileage);
    }

    /** 기준 km + 주기 km (04 §6). 기준 km가 없거나 합이 INT 범위를 넘으면 null. */
    private static Integer nextDueMileage(Integer baseMileage, int cycleKm) {
        if (baseMileage == null) {
            return null;
        }
        long sum = (long) baseMileage + cycleKm;
        return sum > Integer.MAX_VALUE ? null : (int) sum;
    }

    /**
     * 월평균 주행거리로 구한 km 기준 도달 예상일 (04 F-CYC-03). 기간 기준보다 빠를 때만 값이 있고(먼저 오는 날), 환산할 수 없으면 비어 있다.
     *
     * <p>차량 전체 기록 중 주행거리가 있는 것을 (기록일, km) 점으로 모은다. 같은 기록일은 그날 가장 큰 km 하나다. 서로 다른 기록일이 2개
     * 미만이면(T17·T19) 또는 최근 km ≤ 가장 오래된 km이면(월평균 0 이하, T18) 환산하지 않는다.
     *
     * <p>04는 「기준 기록일 + (주기 km × 30 ÷ 월평균)일, 소수점 버림」이고 월평균 = (km 차) ÷ (일수 ÷ 30)이므로 식을 정리하면
     * ⌊주기 km × 일수 ÷ km 차⌋일과 같다. 월평균을 먼저 소수로 구하면 부동소수 오차로 하루 빠질 수 있어 {@code long}으로 정수 계산한다.
     * 예상일이 기간 기준보다 늦으면 일수만 비교하고 날짜를 만들지 않으므로 아주 먼 값에서 날짜 범위를 넘지 않는다.
     */
    private static Optional<LocalDate> estimatedKmDueDate(int cycleKm, LocalDate baseDate, LocalDate dateBasedDue,
                                                          List<CycleRecord> vehicleRecords) {
        TreeMap<LocalDate, Integer> kmByDate = new TreeMap<>();
        for (CycleRecord record : vehicleRecords) {
            if (record.mileage() != null) {
                kmByDate.merge(record.date(), record.mileage(), Math::max);
            }
        }
        if (kmByDate.size() < 2) {
            return Optional.empty();
        }
        Map.Entry<LocalDate, Integer> oldest = kmByDate.firstEntry();
        Map.Entry<LocalDate, Integer> latest = kmByDate.lastEntry();
        long kmDelta = (long) latest.getValue() - oldest.getValue();
        if (kmDelta <= 0) {
            return Optional.empty();
        }
        long days = ChronoUnit.DAYS.between(oldest.getKey(), latest.getKey());
        long estimatedDays = (long) cycleKm * days / kmDelta;
        // 먼저 오는 날: 기간 기준보다 빠를 때만 예상일을 쓴다(같거나 늦으면 기간 기준)
        if (estimatedDays >= ChronoUnit.DAYS.between(baseDate, dateBasedDue)) {
            return Optional.empty();
        }
        return Optional.of(baseDate.plusDays(estimatedDays));
    }

    @Override
    public CycleNotes judgeNotes(List<CycleNoteRecord> records) {
        Objects.requireNonNull(records, "records");

        // 근거: 04 F-CYC-02 — 두 표시 모두 "그 항목의 가장 최근 기록" 하나만 본다. 이후 같은 항목이 다시 기록되면
        // 가장 최근 기록이 바뀌어 앞선 표시가 사라진다 (구분 무관)
        Optional<CycleNoteRecord> latest = records.stream().max(NOTE_LATEST_FIRST_ORDER);
        if (latest.isEmpty()) {
            return CycleNotes.NONE;
        }
        CycleNoteRecord last = latest.get();

        return switch (last.kind()) {
            // 근거: 04 F-CYC-02 "지난 점검 주의" — 가장 최근 기록이 점검이고 결과가 주의 (T15)
            case INSPECT_CAUTION -> new CycleNotes(null, new CycleNote(last.date(), last.memo()));
            // 근거: 04 F-CYC-02 "지난 방문 거절" — 가장 최근 기록이 거절이고 기준 기록보다 늦음 (T14). 거절은 주기를 다시
            // 시작하지 않는 기록이라 기준 기록이 될 수 없고, 전체에서 가장 최근이므로 기준 기록보다 늦다는 조건은 이 선택에 이미
            // 포함된다. 기준 기록이 아직 없고 거절만 있어도 표시한다(04에 정의가 없는 경우의 결정: 표시. 이때 상태는 미확인이라
            // 14번 대상 목록에는 오르지 않는다). 상태·주기는 건드리지 않는다
            case DECLINE -> new CycleNotes(new CycleNote(last.date(), last.memo()), null);
            case OTHER -> CycleNotes.NONE;
        };
    }
}
