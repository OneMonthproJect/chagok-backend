package com.wanted.chagok.domain.cycle;

import static org.assertj.core.api.Assertions.assertThat;

import com.wanted.chagok.domain.cycle.api.CycleRecord;
import com.wanted.chagok.domain.cycle.api.CycleRule;
import com.wanted.chagok.domain.cycle.api.DueReason;
import com.wanted.chagok.domain.cycle.api.ItemCycleCalculator;
import com.wanted.chagok.domain.cycle.api.ItemCycleResult;
import com.wanted.chagok.domain.cycle.api.ItemStatus;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

/**
 * 04 F-CYC-03 월평균 주행거리 추정 (P1), 주기 계산 테스트 T16~T21과 경계. 기준: 엔진오일 6개월/10,000km (D-01).
 * 오늘은 인자로 고정한다. DB·Spring 없이 돈다. 호출하는 쪽이 넘기는 「차량의 모든 기록」은 여기서 직접 만든다.
 */
class ItemCycleCalculatorMonthlyMileageTest {

    private static final CycleRule OIL = new CycleRule(6, 10_000);

    private final ItemCycleCalculator calculator = ItemCycleCalculator.standard();

    private static final AtomicLong NEXT_ID = new AtomicLong(1);

    private static CycleRecord replace(String date, Integer mileage) {
        return record(date, mileage, true, "REPLACE");
    }

    private static CycleRecord external(String date, Integer mileage) {
        return record(date, mileage, true, "EXTERNAL");
    }

    private static CycleRecord inspect(String date, Integer mileage) {
        return record(date, mileage, false, "INSPECT");
    }

    private static CycleRecord decline(String date, Integer mileage) {
        return record(date, mileage, false, "DECLINE");
    }

    private static CycleRecord record(String date, Integer mileage, boolean resetsCycle, String type) {
        LocalDate d = LocalDate.parse(date);
        return new CycleRecord(d, mileage, resetsCycle, d.atTime(10, 0), NEXT_ID.getAndIncrement(), type);
    }

    private static LocalDate d(String iso) {
        return LocalDate.parse(iso);
    }

    /** 엔진오일 항목의 기록(itemRecords)과 같은 차량의 모든 기록(vehicleRecords)으로 계산한다. */
    private ItemCycleResult calc(List<CycleRecord> itemRecords, List<CycleRecord> vehicleRecords, String today, Integer visitMileage) {
        return calculator.calculate(OIL, itemRecords, d(today), visitMileage, vehicleRecords);
    }

    // ---------- T16~T21 ----------

    @Test
    void T16_기록_2회_이상이고_예상일이_기간_기준보다_빠르면_다음_정비일은_예상일() {
        CycleRecord first = replace("2026-01-01", 40_000);
        CycleRecord base = replace("2026-03-01", 45_000);

        ItemCycleResult result = calc(List.of(first, base), List.of(first, base), "2026-05-01", null);

        // 59일에 5,000km → 10,000km는 ⌊10,000 × 59 ÷ 5,000⌋ = 118일 뒤. 기간 기준(2026-09-01)보다 빠르다
        assertThat(result.nextDueDate()).isEqualTo(d("2026-03-01").plusDays(118));
        assertThat(result.nextDueDate()).isBefore(d("2026-09-01"));
        assertThat(result.baseRecord().date()).isEqualTo(d("2026-03-01"));
        assertThat(result.nextDueMileage()).isEqualTo(55_000); // 다음 km는 F-CYC-01 그대로
    }

    @Test
    void T17_주행거리_기록_1회는_환산하지_않는다() {
        CycleRecord only = replace("2026-03-01", 45_000);

        ItemCycleResult result = calc(List.of(only), List.of(only), "2026-05-01", null);

        assertThat(result.nextDueDate()).isEqualTo(d("2026-09-01"));
    }

    @Test
    void T18_서로_다른_기록일_2건이어도_뒤_km가_앞_km_이하이면_환산하지_않는다() {
        CycleRecord first = replace("2026-01-01", 45_000);
        CycleRecord lower = replace("2026-03-01", 44_000);
        CycleRecord equal = replace("2026-03-01", 45_000);

        assertThat(calc(List.of(first, lower), List.of(first, lower), "2026-05-01", null).nextDueDate())
            .isEqualTo(d("2026-09-01"));
        // km 차가 0이면 월평균 0 — 0으로 나누지 않고 기간 기준만 쓴다
        assertThat(calc(List.of(first, equal), List.of(first, equal), "2026-05-01", null).nextDueDate())
            .isEqualTo(d("2026-09-01"));
    }

    @Test
    void T19_같은_기록일의_행에만_주행거리가_있으면_기록일이_1개라_환산하지_않는다() {
        CycleRecord oil = replace("2026-03-01", 45_000);
        CycleRecord filter = replace("2026-03-01", 45_500); // 같은 방문의 다른 항목

        ItemCycleResult result = calc(List.of(oil), List.of(oil, filter), "2026-05-01", null);

        assertThat(result.nextDueDate()).isEqualTo(d("2026-09-01"));
    }

    @Test
    void T20_외부_기록의_주행거리도_센다() {
        CycleRecord first = replace("2026-01-01", 40_000);
        CycleRecord base = external("2026-04-11", 47_000);

        ItemCycleResult result = calc(List.of(first, base), List.of(first, base), "2026-05-01", null);

        // 100일에 7,000km(월평균 2,100km) → ⌊10,000 × 100 ÷ 7,000⌋ = 142일(142.86 버림), 기간 기준은 2026-10-11
        assertThat(result.nextDueDate()).isEqualTo(d("2026-08-31"));
        assertThat(result.nextDueDate()).isBefore(d("2026-10-11"));
        assertThat(result.baseRecord().type()).isEqualTo("EXTERNAL");
    }

    @Test
    void T21_기준_기록에_주행거리가_없어도_같은_차량의_다른_항목_기록으로_월평균을_계산한다() {
        CycleRecord base = replace("2026-04-11", null); // 엔진오일, 주행거리 없음
        CycleRecord filter = replace("2026-01-01", 40_000); // 같은 차량의 에어컨필터
        CycleRecord tire = inspect("2026-04-01", 49_000); // 타이어 점검(주기를 다시 시작하지 않는 기록도 센다)

        ItemCycleResult result = calc(List.of(base), List.of(base, filter, tire), "2026-05-01", null);

        // 90일에 9,000km(월평균 3,000km) → ⌊10,000 × 90 ÷ 9,000⌋ = 100일, 기간 기준은 2026-10-11
        assertThat(result.nextDueDate()).isEqualTo(d("2026-07-20"));
        assertThat(result.nextDueMileage()).isNull(); // 기준 기록에 km가 없으면 다음 km도 없다
    }

    // ---------- 먼저 오는 날과 판정 ----------

    @Test
    void T22_예상일이_기간_기준보다_늦으면_기간_기준을_쓴다() {
        CycleRecord first = replace("2026-01-01", 40_000);
        CycleRecord base = replace("2026-03-01", 40_500); // 59일에 500km → 10,000km는 1,180일 뒤

        ItemCycleResult result = calc(List.of(first, base), List.of(first, base), "2026-05-01", null);

        assertThat(result.nextDueDate()).isEqualTo(d("2026-09-01"));
    }

    @Test
    void 예상일이_기간_기준과_같은_날이면_그_날이다() {
        // 기준일 2026-03-01 + 6개월 = 2026-09-01(기간 기준)은 184일 뒤다. 184일에 10,000km면 예상일도 정확히 184일 뒤라 같은 날이다
        CycleRecord first = replace("2025-08-29", 40_000);
        CycleRecord base = replace("2026-03-01", 50_000);
        assertThat(java.time.temporal.ChronoUnit.DAYS.between(d("2025-08-29"), d("2026-03-01"))).isEqualTo(184);

        ItemCycleResult result = calc(List.of(first, base), List.of(first, base), "2026-05-01", null);

        assertThat(result.nextDueDate()).isEqualTo(d("2026-09-01"));
        // 하루 덜 걸리면(184일에 10,001km → 183일) 예상일이 하루 빠르다
        CycleRecord fasterBase = replace("2026-03-01", 50_001);
        assertThat(calc(List.of(first, fasterBase), List.of(first, fasterBase), "2026-05-01", null).nextDueDate())
            .isEqualTo(d("2026-03-01").plusDays(183));
    }

    @Test
    void 예상일에_도달하면_도래이고_이유는_DATE() {
        CycleRecord first = replace("2026-01-01", 40_000);
        CycleRecord base = replace("2026-03-01", 45_000); // 예상일 2026-03-01 + 118일

        LocalDate estimated = d("2026-03-01").plusDays(118);

        ItemCycleResult onDay = calc(List.of(first, base), List.of(first, base), estimated.toString(), null);
        assertThat(onDay.status()).isEqualTo(ItemStatus.DUE);
        assertThat(onDay.dueReason()).isEqualTo(DueReason.DATE);

        ItemCycleResult dayBefore = calc(List.of(first, base), List.of(first, base), estimated.minusDays(1).toString(), null);
        assertThat(dayBefore.status()).isEqualTo(ItemStatus.SOON); // 예상일 하루 전은 임박(1개월 이내)
        assertThat(dayBefore.dueReason()).isNull();

        ItemCycleResult farBefore = calc(List.of(first, base), List.of(first, base), estimated.minusMonths(1).minusDays(1).toString(), null);
        assertThat(farBefore.status()).isEqualTo(ItemStatus.AHEAD);
    }

    @Test
    void 월평균_없이는_여유인_날도_예상일_기준으로는_도래가_된다() {
        CycleRecord first = replace("2026-01-01", 40_000);
        CycleRecord base = replace("2026-03-01", 45_000);

        // 기간 기준(2026-09-01)으로는 아직 여유지만 예상일(2026-06-27)을 지났다
        ItemCycleResult withTrend = calc(List.of(first, base), List.of(first, base), "2026-07-01", null);
        ItemCycleResult withoutTrend = calculator.calculate(OIL, List.of(first, base), d("2026-07-01"), null);

        assertThat(withTrend.status()).isEqualTo(ItemStatus.DUE);
        assertThat(withoutTrend.status()).isEqualTo(ItemStatus.AHEAD);
    }

    @Test
    void 방문_주행거리로_넘은_도래는_여전히_KM이다() {
        CycleRecord first = replace("2026-01-01", 40_000);
        CycleRecord base = replace("2026-03-01", 45_000);

        // 예상일 전이고 방문 주행거리가 기준 km + 주기 km(55,000)에 닿았다
        ItemCycleResult result = calc(List.of(first, base), List.of(first, base), "2026-04-01", 55_000);

        assertThat(result.status()).isEqualTo(ItemStatus.DUE);
        assertThat(result.dueReason()).isEqualTo(DueReason.KM);
    }

    @Test
    void 방문_주행거리는_월평균에_넣지_않는다() {
        CycleRecord base = replace("2026-03-01", 45_000);

        // 기록은 1회뿐이다. 방문 때 입력한 값이 있어도 점으로 세지 않으므로 환산하지 않는다(T17)
        ItemCycleResult result = calc(List.of(base), List.of(base), "2026-05-01", 52_000);

        assertThat(result.nextDueDate()).isEqualTo(d("2026-09-01"));
    }

    // ---------- 점을 세는 규칙 ----------

    @Test
    void 같은_기록일의_점은_하나로_보고_km는_그날_가장_큰_값을_쓴다() {
        CycleRecord first = replace("2026-01-01", 40_000);
        CycleRecord firstSameDay = inspect("2026-01-01", 40_500); // 같은 날 더 큰 km
        CycleRecord base = replace("2026-03-01", 45_000);

        ItemCycleResult result = calc(List.of(first, base), List.of(first, firstSameDay, base), "2026-05-01", null);

        // 가장 오래된 점은 (2026-01-01, 40,500): 59일에 4,500km → ⌊10,000 × 59 ÷ 4,500⌋ = 131일
        assertThat(result.nextDueDate()).isEqualTo(d("2026-03-01").plusDays(131));
    }

    @Test
    void 구분과_무관하게_센다_거절_점검_교체_외부_모두_주행거리가_있으면_점이다() {
        CycleRecord base = replace("2026-04-11", null);
        CycleRecord declined = decline("2026-01-01", 40_000);
        CycleRecord inspected = inspect("2026-04-01", 49_000);

        ItemCycleResult result = calc(List.of(base), List.of(base, declined, inspected), "2026-05-01", null);

        assertThat(result.nextDueDate()).isEqualTo(d("2026-07-20")); // T21과 같다
    }

    @Test
    void 주행거리가_없는_기록은_점이_아니다() {
        CycleRecord first = replace("2026-01-01", 40_000);
        CycleRecord noKm = replace("2026-02-01", null);
        CycleRecord base = replace("2026-03-01", null);

        ItemCycleResult result = calc(List.of(first, noKm, base), List.of(first, noKm, base), "2026-05-01", null);

        assertThat(result.nextDueDate()).isEqualTo(d("2026-09-01")); // 점이 하나뿐
    }

    @Test
    void 가장_오래된_점과_가장_늦은_점만_본다_가운데_점은_영향이_없다() {
        CycleRecord first = replace("2026-01-01", 40_000);
        CycleRecord middle = inspect("2026-02-01", 90_000); // 가운데 값이 커도 월평균에는 들어가지 않는다
        CycleRecord base = replace("2026-03-01", 45_000);

        ItemCycleResult withMiddle = calc(List.of(first, base), List.of(first, middle, base), "2026-05-01", null);
        ItemCycleResult withoutMiddle = calc(List.of(first, base), List.of(first, base), "2026-05-01", null);

        assertThat(withMiddle.nextDueDate()).isEqualTo(withoutMiddle.nextDueDate());
    }

    @Test
    void 기록_목록의_순서와_관계없이_같은_결과() {
        CycleRecord first = replace("2026-01-01", 40_000);
        CycleRecord mid = inspect("2026-02-01", 42_000);
        CycleRecord base = replace("2026-03-01", 45_000);
        List<CycleRecord> vehicle = new ArrayList<>(List.of(first, mid, base));

        LocalDate expected = calc(List.of(first, base), vehicle, "2026-05-01", null).nextDueDate();
        Collections.reverse(vehicle);

        assertThat(calc(List.of(base, first), vehicle, "2026-05-01", null).nextDueDate()).isEqualTo(expected);
    }

    // ---------- 호환·방어 ----------

    @Test
    void 차량_기록이_비어_있으면_4인자_계산과_같다() {
        CycleRecord base = replace("2026-03-01", 45_000);

        assertThat(calc(List.of(base), List.of(), "2026-05-01", null))
            .isEqualTo(calculator.calculate(OIL, List.of(base), d("2026-05-01"), null));
    }

    @Test
    void 기준_기록이_없으면_예상일도_없다_미확인() {
        CycleRecord first = replace("2026-01-01", 40_000);
        CycleRecord inspect = inspect("2026-03-01", 45_000);

        ItemCycleResult result = calc(List.of(inspect), List.of(first, inspect), "2026-05-01", null);

        assertThat(result.status()).isEqualTo(ItemStatus.UNKNOWN);
        assertThat(result.nextDueDate()).isNull();
    }

    @Test
    void 아주_작은_km_차이로_예상일이_아주_멀어도_날짜_범위를_넘지_않고_기간_기준을_쓴다() {
        CycleRecord first = replace("2000-01-01", 100_000);
        CycleRecord base = replace("2026-03-01", 100_001); // 26년에 1km → 예상일은 수억 일 뒤

        ItemCycleResult result = calc(List.of(first, base), List.of(first, base), "2026-05-01", null);

        assertThat(result.nextDueDate()).isEqualTo(d("2026-09-01"));
    }

    @Test
    void 정수식은_월평균을_먼저_소수로_구했을_때의_하루_오차가_없다() {
        // 7일에 1,000km → 월평균 4,285.71…km. 10,000km는 정확히 70일 뒤다(월평균을 먼저 구하면 69일로 하루 빠질 수 있다)
        CycleRecord first = replace("2026-01-01", 40_000);
        CycleRecord base = replace("2026-01-08", 41_000);

        ItemCycleResult result = calc(List.of(first, base), List.of(first, base), "2026-01-09", null);

        assertThat(result.nextDueDate()).isEqualTo(d("2026-01-08").plusDays(70));
    }
}
