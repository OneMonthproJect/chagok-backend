package com.wanted.chagok.screen.stats.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.wanted.chagok.screen.stats.dto.ReportResponse;
import com.wanted.chagok.screen.stats.dto.ReportResponse.ChartSummary;
import com.wanted.chagok.screen.stats.dto.ReportResponse.Comparison;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * P2-E2 1단계 — 비교 문턱과 차트별 요약 문장 틀(계약 chagok-docs#335 issuecomment-7372537183, 확정값 7372422712).
 * 같은 응답이면 같은 문장, 비교 근거가 없으면 증감을 말하지 않음, 데이터 0건이면 한 문장.
 */
class ReportNarratorTest {

    private static final LocalDate D = LocalDate.of(2026, 11, 24);

    @Test
    @DisplayName("건수 비교: 차이 2건부터 UP·DOWN, 1건은 SAME, 항상 비교 가능")
    void countThreshold() {
        assertThat(ReportNarrator.compareCount("X", 7, 5).direction()).isEqualTo("UP");
        assertThat(ReportNarrator.compareCount("X", 6, 5).direction()).isEqualTo("SAME");
        assertThat(ReportNarrator.compareCount("X", 3, 5).direction()).isEqualTo("DOWN");
        assertThat(ReportNarrator.compareCount("X", 0, 0).comparable()).isTrue();
    }

    @Test
    @DisplayName("비율 비교: 두 분모 모두 5 이상일 때만, 차이 0.05 정확히는 UP, 0.0499는 SAME, 값이 null이면 비교 안 함")
    void rateThresholdAndBase() {
        assertThat(ReportNarrator.compareRate("X", 0.25, 5, 0.2, 5).direction()).isEqualTo("UP");      // 정확히 5%p
        assertThat(ReportNarrator.compareRate("X", 0.2499, 5, 0.2, 5).direction()).isEqualTo("SAME");
        assertThat(ReportNarrator.compareRate("X", 0.1, 5, 0.2, 5).direction()).isEqualTo("DOWN");
        Comparison small = ReportNarrator.compareRate("X", 0.5, 4, 0.1, 10);
        assertThat(small.comparable()).isFalse();
        assertThat(small.direction()).isNull();
        assertThat(small.change()).isEqualTo(0.4);
        Comparison none = ReportNarrator.compareRate("X", null, 0, 0.1, 10);
        assertThat(none.comparable()).isFalse();
        assertThat(none.change()).isNull();
    }

    @Test
    @DisplayName("비율 문장: 높아짐·낮아짐·비슷함·비교 안 함, 퍼센트는 소수 첫째 자리(정수면 소수점 없음)")
    void rateSentence() {
        assertThat(ReportNarrator.rateSentence("취소율", ReportNarrator.compareRate("CANCEL_RATE", 0.125, 8, 0.0, 5), 7))
            .isEqualTo("취소율이 직전 7일 0%에서 12.5%로 높아졌습니다.");
        assertThat(ReportNarrator.rateSentence("취소율", ReportNarrator.compareRate("CANCEL_RATE", 0.1, 10, 0.4, 5), 30))
            .isEqualTo("취소율이 직전 30일 40%에서 10%로 낮아졌습니다.");
        assertThat(ReportNarrator.rateSentence("취소율", ReportNarrator.compareRate("CANCEL_RATE", 0.1, 10, 0.12, 5), 30))
            .isEqualTo("취소율은 직전 30일과 비슷합니다(10%).");
        assertThat(ReportNarrator.rateSentence("재방문 고객 비율", ReportNarrator.compareRate("RETURNING_RATE", 0.4, 4, 0.1, 10), 30))
            .isEqualTo("비교할 기록이 적어 재방문 고객 비율 변화는 판단하지 않습니다.");
        assertThat(ReportNarrator.pct(1.0 / 3)).isEqualTo("33.3%");
        assertThat(ReportNarrator.pct(null)).isEqualTo("—");
    }

    @Test
    @DisplayName("데이터가 없으면 차트마다 한 문장만 — 「기록이 없습니다」류, 제안 연결 없음")
    void emptyReportOneSentenceEach() {
        List<ChartSummary> s = ReportNarrator.summarize(report(empty(), 0, List.of(), List.of(), List.of(), List.of(), false, 0, 0));

        assertThat(s).hasSize(14).allSatisfy(x -> { // E1 연동 BUSINESS_HOURS가 14번째(미설정 → 한 문장)
            assertThat(x.sentences()).hasSize(1);
            assertThat(x.suggestionIds()).isEmpty();
        });
        assertThat(s.get(0).sentences()).containsExactly("이 기간 예약 기록이 없습니다.");
        assertThat(s.get(5).sentences()).containsExactly("취소 뒤 다시 예약·방문이 확인되지 않은 차량은 없습니다.");
    }

    @Test
    @DisplayName("추이: 오늘이 포함된 기간에 예약이 줄면 「더 늘 수 있습니다」, 과거 기간이면 「줄었습니다」")
    void trendInProgress() {
        ReportResponse.Reservations res = reservations(10, Map.of("COMPLETED", 10L), 14);
        List<ReportResponse.DayCount> days = List.of(new ReportResponse.DayCount(D, 3, 0), new ReportResponse.DayCount(D.plusDays(1), 7, 0));

        ReportResponse today = report(res, 0, days, List.of(), List.of(), List.of(), true, 0, 0);
        assertThat(ReportNarrator.summarize(today).get(0).sentences()).containsExactly(
            "이 기간 예약은 10건이고, 취소를 뺀 예약이 가장 많았던 날은 11월 25일(7건)입니다.",
            "직전 7일보다 예약이 4건 적지만, 오늘이 포함된 기간이라 더 늘 수 있습니다.");
        ReportResponse past = report(res, 0, days, List.of(), List.of(), List.of(), false, 0, 0);
        assertThat(ReportNarrator.summarize(past).get(0).sentences().get(1)).isEqualTo("직전 7일보다 예약이 4건 줄었습니다.");
    }

    @Test
    @DisplayName("상태: 아직 결과가 나지 않은 예약이 있으면 확정 아님을 말하고 취소율 비교는 하지 않는다")
    void statusOpenReservations() {
        Map<String, Long> by = new LinkedHashMap<>(Map.of("RESERVED", 3L, "COMPLETED", 5L, "CANCELED", 2L));
        ReportResponse r = report(reservations(10, by, 10), 0, List.of(), List.of(), List.of(), List.of(), false, 0, 0);

        assertThat(ReportNarrator.summarize(r).get(1).sentences()).containsExactly(
            "가장 많은 상태는 「방문 완료」 5건(50%)입니다.",
            "아직 결과가 나지 않은 예약 3건이 있어 상태 구성은 기간이 지나면 바뀔 수 있습니다.");
    }

    @Test
    @DisplayName("요일·시간: 5건 미만이면 쏠림을 판단하지 않는다, 5건 이상이면 가장 많은 요일")
    void weekdayHourSmallSample() {
        List<ReportResponse.WeekdayHourCount> cells = List.of(new ReportResponse.WeekdayHourCount("MONDAY", 10, 3),
            new ReportResponse.WeekdayHourCount("TUESDAY", 9, 1));
        List<ReportResponse.WeekdayCount> wd = List.of(new ReportResponse.WeekdayCount("MONDAY", 3, 1, 3.0),
            new ReportResponse.WeekdayCount("TUESDAY", 1, 1, 1.0));
        ReportResponse four = report(reservations(4, Map.of("COMPLETED", 4L), 4), 0, List.of(), cells, wd, List.of(), false, 0, 0);
        assertThat(ReportNarrator.summarize(four).get(2).sentences()).containsExactly(
            "예약이 가장 많은 시간대는 월요일 10시(3건)입니다.", "예약이 4건뿐이라 요일·시간대 쏠림은 판단하지 않습니다.");

        List<ReportResponse.WeekdayHourCount> five = List.of(new ReportResponse.WeekdayHourCount("MONDAY", 10, 3),
            new ReportResponse.WeekdayHourCount("TUESDAY", 9, 2));
        ReportResponse r5 = report(reservations(5, Map.of("COMPLETED", 5L), 5), 0, List.of(), five,
            List.of(new ReportResponse.WeekdayCount("MONDAY", 3, 1, 3.0), new ReportResponse.WeekdayCount("TUESDAY", 2, 1, 2.0)), List.of(), false, 0, 0);
        assertThat(ReportNarrator.summarize(r5).get(2).sentences().get(1)).isEqualTo("요일로는 월요일이 3건으로 가장 많습니다.");
    }

    @Test
    @DisplayName("연락: R3가 있으면 다시 연락 확인 문장과 R3 연결, 「예약함」 비율은 전환율이라고 하지 않는다")
    void contactsWithR3() {
        ReportResponse.Contacts contacts = new ReportResponse.Contacts(6, Map.of("ABSENT", 3L, "RESERVED", 2L, "REFUSED", 1L),
            Map.of("ABSENT", 0.5, "RESERVED", 0.3333, "REFUSED", 0.1667), 5, null);
        ReportResponse r = withContacts(contacts, List.of(new ReportResponse.Suggestion("R3", "m", Map.of(), "CONTACTED_LIST")));

        ChartSummary s = ReportNarrator.summarize(r).get(4);
        assertThat(s.sentences()).containsExactly("연락 결과 중 가장 많은 것은 「부재」 3건입니다.",
            "부재·연락함 뒤 예약이 확인되지 않은 고객이 있어 다시 연락할지 확인해 보세요.");
        assertThat(s.suggestionIds()).containsExactly("R3");
        assertThat(String.join(" ", s.sentences())).doesNotContain("전환");
    }

    @Test
    @DisplayName("취소 시점: 시각 기록 전 취소만 있으면 판단 안 함, 5건 미만이면 재예약 비율은 참고")
    void cancellationsWithoutTime() {
        Map<String, Long> zero = Map.of("SAME_DAY", 0L, "D1_2", 0L, "D3_7", 0L, "D8_PLUS", 0L);
        ReportResponse onlyOld = report(empty(), 0, List.of(), List.of(), List.of(), List.of(), false, 0, 3, zero);
        assertThat(ReportNarrator.summarize(onlyOld).get(6).sentences())
            .containsExactly("취소 시각이 기록되기 전의 취소만 있어 취소 시점과 재예약은 판단하지 않습니다.");

        Map<String, Long> lead = Map.of("SAME_DAY", 1L, "D1_2", 2L, "D3_7", 0L, "D8_PLUS", 0L);
        ReportResponse three = report(empty(), 0, List.of(), List.of(), List.of(), List.of(), false, 3, 0, lead);
        assertThat(ReportNarrator.summarize(three).get(6).sentences()).containsExactly(
            "취소 시각이 기록된 3건 중 1~2일 전 취소가 2건으로 가장 많습니다.", "시각이 기록된 취소가 3건뿐이라 14일 안 재예약 비율은 참고만 해 주세요.");
    }

    @Test
    @DisplayName("항목·담당: 거절 기록 안내, 담당 한 명이면 「모두」, 평가가 아님을 밝힌다")
    void itemsAndAssignees() {
        List<ReportResponse.ItemCount> items = List.of(
            new ReportResponse.ItemCount(1, "엔진오일", 9, Map.of("REPLACE", 6L, "EXTERNAL", 1L, "DECLINE", 2L)),
            new ReportResponse.ItemCount(2, "타이어 상태 점검", 6, Map.of("INSPECT", 6L)));
        List<ReportResponse.AssigneeCount> one = List.of(new ReportResponse.AssigneeCount(7, "김정비", 4, 3));
        ReportResponse r = report(empty(), 0, List.of(), List.of(), List.of(), items, false, 0, 0, null, one);

        List<ChartSummary> s = ReportNarrator.summarize(r);
        assertThat(s.get(7).sentences()).containsExactly("기록이 가장 많은 항목은 엔진오일(9건)입니다.",
            "고객이 거절한 기록이 2건 있어 다음 방문 때 다시 안내할지 확인해 보세요.");
        assertThat(s.get(8).sentences()).containsExactly("이 기간 예약(취소 제외)은 모두 김정비에게 배정됐습니다.",
            "배정 건수는 소요 시간·난이도를 반영하지 않아 업무 평가에는 쓰지 않습니다.");
    }

    @Test
    @DisplayName("해를 넘는 기간(1년 버튼)이면 가장 많은 날에 연도를 붙인다")
    void trendYearWhenCrossingYear() {
        ReportResponse.Reservations res = reservations(3, Map.of("COMPLETED", 3L), 3);
        ReportResponse r = report(res, 0, List.of(new ReportResponse.DayCount(LocalDate.of(2025, 12, 31), 3, 0)), List.of(), List.of(), List.of(),
            false, 0, 0);
        ReportResponse crossing = new ReportResponse(new ReportResponse.Period(LocalDate.of(2025, 12, 4), LocalDate.of(2026, 12, 3), 365),
            r.previousPeriod(), r.reservations(), r.byDay(), r.byWeekday(), r.byHour(), r.byWeekdayHour(), r.visits(), r.contacts(),
            r.canceledNotRebooked(), r.cancellations(), r.byAssignee(), r.byItem(), r.suggestions(), r.includesToday(), r.comparison(), List.of(),
            List.of(), null, null, List.of(), null);
        assertThat(ReportNarrator.summarize(crossing).get(0).sentences().get(0)).contains("2025년 12월 31일(3건)");
        assertThat(ReportNarrator.summarize(r).get(0).sentences().get(0)).contains("가장 많았던 날은 12월 31일(3건)");
    }

    @Test
    @DisplayName("같은 응답이면 같은 문장(결정적)")
    void deterministic() {
        ReportResponse r = report(reservations(10, Map.of("COMPLETED", 10L), 14), 0,
            List.of(new ReportResponse.DayCount(D, 10, 0)), List.of(), List.of(), List.of(), true, 0, 0);
        assertThat(ReportNarrator.summarize(r)).isEqualTo(ReportNarrator.summarize(r));
    }

    // ---- 재료 ----

    private static ReportResponse.Reservations empty() {
        return reservations(0, Map.of(), 0);
    }

    private static ReportResponse.Reservations reservations(long total, Map<String, Long> by, long previousTotal) {
        Map<String, Long> byStatus = new LinkedHashMap<>();
        Map<String, Double> rate = new LinkedHashMap<>();
        for (String s : List.of("RESERVED", "IN_PROGRESS", "COMPLETED", "CANCELED", "NO_SHOW")) {
            byStatus.put(s, by.getOrDefault(s, 0L));
            rate.put(s, ReportService.rate(by.getOrDefault(s, 0L), total));
        }
        return new ReportResponse.Reservations(total, byStatus, rate, ReportService.rate(byStatus.get("CANCELED"), total), null, total,
            previousTotal, 0, total - previousTotal);
    }

    private static ReportResponse report(ReportResponse.Reservations res, long ignored, List<ReportResponse.DayCount> days,
                                         List<ReportResponse.WeekdayHourCount> cells, List<ReportResponse.WeekdayCount> wd,
                                         List<ReportResponse.ItemCount> items, boolean today, long withTime, long withoutTime) {
        return report(res, ignored, days, cells, wd, items, today, withTime, withoutTime, null);
    }

    private static ReportResponse report(ReportResponse.Reservations res, long ignored, List<ReportResponse.DayCount> days,
                                         List<ReportResponse.WeekdayHourCount> cells, List<ReportResponse.WeekdayCount> wd,
                                         List<ReportResponse.ItemCount> items, boolean today, long withTime, long withoutTime,
                                         Map<String, Long> lead) {
        return report(res, ignored, days, cells, wd, items, today, withTime, withoutTime, lead, List.of());
    }

    private static ReportResponse report(ReportResponse.Reservations res, long ignored, List<ReportResponse.DayCount> days,
                                         List<ReportResponse.WeekdayHourCount> cells, List<ReportResponse.WeekdayCount> wd,
                                         List<ReportResponse.ItemCount> items, boolean today, long withTime, long withoutTime,
                                         Map<String, Long> lead, List<ReportResponse.AssigneeCount> assignees) {
        Map<String, Long> leadTime = lead != null ? lead : Map.of("SAME_DAY", 0L, "D1_2", 0L, "D3_7", 0L, "D8_PLUS", 0L);
        ReportResponse.Contacts contacts = new ReportResponse.Contacts(0, Map.of(), Map.of(), 0, null);
        return build(res, days, cells, wd, items, today, new ReportResponse.Cancellations(withTime, withoutTime, 0,
            ReportService.rate(0, withTime), leadTime, null, 0), contacts, List.of(), assignees);
    }

    private static ReportResponse withContacts(ReportResponse.Contacts contacts, List<ReportResponse.Suggestion> suggestions) {
        return build(empty(), List.of(), List.of(), List.of(), List.of(), false,
            new ReportResponse.Cancellations(0, 0, 0, null, Map.of("SAME_DAY", 0L, "D1_2", 0L, "D3_7", 0L, "D8_PLUS", 0L), null, 0),
            contacts, suggestions, List.of());
    }

    /** 같은 응답에 영업시간 기준만 바꿔 끼운다(E1 연동) */
    private static ReportResponse withHours(ReportResponse r, ReportResponse.BusinessHours b) {
        return new ReportResponse(r.period(), r.previousPeriod(), r.reservations(), r.byDay(), r.byWeekday(), r.byHour(), r.byWeekdayHour(),
            r.visits(), r.contacts(), r.canceledNotRebooked(), r.cancellations(), r.byAssignee(), r.byItem(), r.suggestions(), r.includesToday(),
            r.comparison(), r.summaries(), r.byWeekdayHourOutcome(), r.noShows(), r.maintenance(), r.assigneeLoads(), r.vehicles(),
            r.cancelReasons(), r.contactReservations(), b);
    }

    private static ReportResponse.BusinessHours hours(int known, int unknown, int open, long[] counts, Double[] averages, long outside,
                                                      long rest, long closed) {
        Map<String, Long> slots = ReportResponse.BusinessHours.zeroSlots();
        slots.put("IN_HOURS", java.util.Arrays.stream(counts).sum());
        slots.put("OUTSIDE_HOURS", outside);
        slots.put("BREAK", rest);
        slots.put("CLOSED_DAY", closed);
        String[] names = {"MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY"};
        List<ReportResponse.BusinessWeekday> wd = new java.util.ArrayList<>();
        for (int i = 0; i < 7; i++) {
            wd.add(new ReportResponse.BusinessWeekday(names[i], averages[i] == null ? 0 : 1, counts[i], averages[i]));
        }
        return new ReportResponse.BusinessHours(true, LocalDate.of(2026, 11, 26), known, unknown, open, known - open, 0, slots, wd, List.of());
    }

    private static ChartSummary businessSummary(ReportResponse.BusinessHours b) {
        ReportResponse base = report(empty(), 0, List.of(), List.of(), List.of(), List.of(), false, 0, 0);
        List<ChartSummary> all = ReportNarrator.summarize(withHours(base, b));
        assertThat(all.get(13).chart()).isEqualTo("BUSINESS_HOURS");
        return all.get(13);
    }

    @Test
    @DisplayName("E1 연동 BUSINESS_HOURS: 예약 0건이면 「…없습니다」, 미설정·모르는 날만 있는 기간이면 영업일 기준으로 보지 않았다는 한 문장")
    void businessHoursNotApplied() {
        assertThat(businessSummary(ReportResponse.BusinessHours.NOT_CONFIGURED).sentences()).containsExactly("이 기간 취소를 뺀 예약이 없습니다.");
        Map<String, Long> unknown = ReportResponse.BusinessHours.zeroSlots();
        unknown.put("UNKNOWN", 3L);
        ReportResponse.BusinessHours notConfigured = new ReportResponse.BusinessHours(false, null, 0, 7, 0, 0, 0, unknown, List.of(), List.of());
        assertThat(businessSummary(notConfigured).sentences()).containsExactly("운영시간이 아직 설정되지 않아 영업일 기준으로 보지 않았습니다.");
        ReportResponse.BusinessHours before = new ReportResponse.BusinessHours(true, LocalDate.of(2026, 12, 4), 0, 7, 0, 0, 0, unknown, List.of(),
            List.of());
        assertThat(businessSummary(before).sentences())
            .containsExactly("이 기간은 운영시간을 알 수 없는 날(처음 저장한 12월 4일 전 등)이라 영업일 기준으로 보지 않았습니다.");
    }

    @Test
    @DisplayName("E1 연동 BUSINESS_HOURS: 영업일 평균이 가장 높은 요일(같으면 앞 요일) + 운영시간 밖 예약 → 없으면 모르는 날 → 둘 다 없으면 한 문장")
    void businessHoursSentences() {
        Double[] avg = {1.5, 2.5, 2.5, null, 1.0, 0.0, null};
        long[] cnt = {3, 5, 5, 0, 2, 0, 0};
        assertThat(businessSummary(hours(7, 0, 5, cnt, avg, 1, 2, 1)).sentences()).containsExactly(
            "영업일 5일 기준 하루 평균 예약은 화요일이 2.5건으로 가장 많습니다.",
            "그날 운영시간 밖에 잡힌 예약이 4건 있습니다(영업시간 밖 1건 · 휴게 2건 · 휴무일 1건).");
        assertThat(businessSummary(hours(5, 2, 5, cnt, avg, 0, 0, 0)).sentences()).containsExactly(
            "영업일 5일 기준 하루 평균 예약은 화요일이 2.5건으로 가장 많습니다.",
            "운영시간을 알 수 없는 2일(처음 저장한 11월 26일 전 등)은 영업일 기준에서 뺐습니다.");
        assertThat(businessSummary(hours(7, 0, 5, cnt, avg, 0, 0, 0)).sentences()).hasSize(1);
        long[] few = {1, 1, 0, 0, 0, 0, 0};
        assertThat(businessSummary(hours(7, 0, 5, few, avg, 0, 0, 0)).sentences())
            .containsExactly("영업일 5일 동안 예약이 2건뿐이라 요일 쏠림은 판단하지 않습니다.");
        assertThat(businessSummary(hours(7, 0, 5, new long[7], avg, 0, 0, 0)).sentences()).containsExactly("이 기간 취소를 뺀 예약이 없습니다.");
        assertThat(businessSummary(hours(7, 0, 5, new long[7], avg, 0, 0, 2)).sentences()).containsExactly(
            "영업일 5일 동안 취소를 뺀 예약이 없습니다.", "그날 운영시간 밖에 잡힌 예약이 2건 있습니다(휴무일 2건).");
        assertThat(businessSummary(hours(2, 0, 0, new long[7], new Double[7], 0, 0, 1)).sentences()).containsExactly(
            "이 기간 운영시간을 아는 날은 모두 휴무일입니다.", "그날 운영시간 밖에 잡힌 예약이 1건 있습니다(휴무일 1건).");
    }

    private static ReportResponse build(ReportResponse.Reservations res, List<ReportResponse.DayCount> days,
                                        List<ReportResponse.WeekdayHourCount> cells, List<ReportResponse.WeekdayCount> wd,
                                        List<ReportResponse.ItemCount> items, boolean today, ReportResponse.Cancellations cancellations,
                                        ReportResponse.Contacts contacts, List<ReportResponse.Suggestion> suggestions,
                                        List<ReportResponse.AssigneeCount> assignees) {
        List<Comparison> comparison = List.of(
            ReportNarrator.compareCount("RESERVATIONS", res.total(), res.previousTotal()),
            ReportNarrator.compareRate("CANCEL_RATE", res.cancelRate(), res.total(), null, 0),
            ReportNarrator.compareRate("RETURNING_RATE", null, 0, null, 0),
            ReportNarrator.compareRate("RESERVED_RESULT_RATE", contacts.byResultRate().get("RESERVED"), contacts.total(), null, 0));
        return new ReportResponse(new ReportResponse.Period(D, D.plusDays(6), 7), new ReportResponse.Period(D.minusDays(7), D.minusDays(1), 7),
            res, days, wd, List.of(), cells, new ReportResponse.Visits(0, 0, 0, 0, null), contacts,
            new ReportResponse.CanceledNotRebooked(0, List.of()), cancellations, assignees, items, suggestions, today, comparison, List.of(),
            List.of(), null, null, List.of(), null);
    }
}
