package com.wanted.chagok.screen.stats.service;

import com.wanted.chagok.screen.stats.dto.ReportResponse;
import com.wanted.chagok.screen.stats.dto.ReportResponse.ChartSummary;
import com.wanted.chagok.screen.stats.dto.ReportResponse.Comparison;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * API 58 직전 기간 비교와 차트별 요약 문장 (P2-E2 1단계 + 2단계 노쇼 요약, 계약 chagok-docs#335 issuecomment-7372537183, 확정값 7372422712).
 * 숫자는 {@link ReportService}가 센 값만 쓰고, 문장은 아래 틀에 그 숫자를 넣는다 — 생성형 AI 없음, 같은 응답이면 같은 문장.
 * 원인·예측은 쓰지 않고, 비교 근거가 없으면 증감을 말하지 않는다(분모 5 미만 = 비교 안 함, PM 결정 5장 ①).
 */
final class ReportNarrator {

    /** 비율 변화를 「높아짐·낮아짐」으로 말하는 최소 차이(5%p, 확정값) */
    static final double RATE_STEP = 0.05;
    /** 건수 변화를 「늘어남·줄어듦」으로 말하는 최소 차이(2건, 확정값) */
    static final long COUNT_STEP = 2;
    /** 비율 비교·쏠림 판단에 필요한 최소 분모(PM 결정 5장 ①과 같은 5) */
    static final long MIN_BASE = 5;

    private static final double EPS = 1e-9;
    private static final List<String> STATUSES = List.of("RESERVED", "IN_PROGRESS", "COMPLETED", "CANCELED", "NO_SHOW");
    private static final Map<String, String> STATUS_LABEL = Map.of("RESERVED", "예약", "IN_PROGRESS", "진행중", "COMPLETED", "방문 완료",
        "CANCELED", "취소", "NO_SHOW", "노쇼");
    private static final List<String> RESULTS = List.of("RESERVED", "ABSENT", "ALREADY_DONE", "CONTACTED", "WRONG_NUMBER", "REFUSED");
    private static final Map<String, String> RESULT_LABEL = Map.of("RESERVED", "예약함", "ABSENT", "부재", "ALREADY_DONE", "이미 정비함",
        "CONTACTED", "연락함", "WRONG_NUMBER", "번호 오류", "REFUSED", "연락 거부");
    private static final List<String> LEADS = List.of("SAME_DAY", "D1_2", "D3_7", "D8_PLUS");
    private static final Map<String, String> LEAD_LABEL = Map.of("SAME_DAY", "예약 당일(또는 지난 뒤)", "D1_2", "1~2일 전", "D3_7", "3~7일 전",
        "D8_PLUS", "8일 이상 전");
    private static final String[] WEEKDAY = {"월요일", "화요일", "수요일", "목요일", "금요일", "토요일", "일요일"};

    private ReportNarrator() {
    }

    // ---- 비교 ----

    static Comparison compareCount(String key, long current, long previous) {
        long change = current - previous;
        String direction = Math.abs(change) >= COUNT_STEP ? (change > 0 ? "UP" : "DOWN") : "SAME";
        return new Comparison(key, "COUNT", current, previous, current, previous, change, true, direction);
    }

    static Comparison compareRate(String key, Double current, long currentBase, Double previous, long previousBase) {
        Double change = current == null || previous == null ? null : Math.round((current - previous) * 10000) / 10000.0;
        boolean comparable = change != null && currentBase >= MIN_BASE && previousBase >= MIN_BASE;
        String direction = null;
        if (comparable) {
            direction = Math.abs(change) + EPS >= RATE_STEP ? (change > 0 ? "UP" : "DOWN") : "SAME";
        }
        return new Comparison(key, "RATE", current, previous, currentBase, previousBase, change, comparable, direction);
    }

    // ---- 요약 ----

    static List<ChartSummary> summarize(ReportResponse r) {
        Map<String, Comparison> cmp = r.comparison().stream().collect(Collectors.toMap(Comparison::key, Function.identity()));
        List<String> suggestionIds = r.suggestions().stream().map(ReportResponse.Suggestion::id).toList();
        int days = r.period().days();
        List<ChartSummary> result = new ArrayList<>();
        result.add(trend(r, cmp.get("RESERVATIONS"), days));
        result.add(status(r, cmp.get("CANCEL_RATE"), days));
        result.add(weekdayHour(r));
        result.add(visits(r, cmp.get("RETURNING_RATE"), days));
        result.add(contacts(r, cmp.get("RESERVED_RESULT_RATE"), days, suggestionIds.contains("R3")));
        result.add(canceledNotRebooked(r, suggestionIds.contains("R2")));
        result.add(cancellations(r, suggestionIds.contains("R10")));
        result.add(items(r));
        result.add(assignees(r));
        result.add(noShows(r, suggestionIds.contains("R6"))); // 2단계 — 1단계 9개 순서는 그대로 두고 뒤에 붙인다
        result.add(maintenance(r, days));                      // P2-E3
        result.add(vehicleModels(r));
        result.add(vehicleBands(r));
        result.add(businessHours(r));                         // E1 연동 — 앞 13개 순서는 그대로 두고 뒤에 붙인다
        return result;
    }

    /**
     * 영업시간 기준(E1 연동, chagok-backend#233): 1문장 = 영업일 기준 요일 평균(가장 많은 요일, 같으면 앞 요일), 2문장 = 영업시간 밖·휴게·휴무일 예약 →
     * 없으면 운영시간을 몰라 뺀 날 → 둘 다 없으면 1문장만. 예약 0건이면 「…없습니다」 한 문장(08 8.10 summaries 공통),
     * 미설정·모르는 날만 있는 기간이면 영업일 기준으로 보지 않았다는 한 문장.
     */
    private static ChartSummary businessHours(ReportResponse r) {
        ReportResponse.BusinessHours b = r.businessHours();
        if (b.reservationsBySlot().values().stream().mapToLong(Long::longValue).sum() == 0) {
            return one("BUSINESS_HOURS", "이 기간 취소를 뺀 예약이 없습니다.");
        }
        if (!b.configured()) {
            return one("BUSINESS_HOURS", "운영시간이 아직 설정되지 않아 영업일 기준으로 보지 않았습니다.");
        }
        if (b.knownDays() == 0) {
            return one("BUSINESS_HOURS", "이 기간은 운영시간을 알 수 없는 날(처음 저장한 " + monthDay(b.effectiveFrom())
                + " 전 등)이라 영업일 기준으로 보지 않았습니다.");
        }
        long openLive = b.byWeekday().stream().mapToLong(ReportResponse.BusinessWeekday::count).sum();
        String first;
        if (b.openDays() == 0) {
            first = "이 기간 운영시간을 아는 날은 모두 휴무일입니다.";
        } else if (openLive == 0) {
            first = "영업일 " + b.openDays() + "일 동안 취소를 뺀 예약이 없습니다.";
        } else if (openLive < MIN_BASE) {
            first = "영업일 " + b.openDays() + "일 동안 예약이 " + openLive + "건뿐이라 요일 쏠림은 판단하지 않습니다.";
        } else {
            ReportResponse.BusinessWeekday top = null;
            for (ReportResponse.BusinessWeekday w : b.byWeekday()) {
                if (w.average() != null && (top == null || w.average() > top.average() + EPS)) {
                    top = w;
                }
            }
            first = "영업일 " + b.openDays() + "일 기준 하루 평균 예약은 " + weekday(top.weekday()) + "이 " + decimal(top.average()) + "건으로 가장 많습니다.";
        }
        Map<String, Long> slots = b.reservationsBySlot();
        long outside = slots.getOrDefault("OUTSIDE_HOURS", 0L);
        long rest = slots.getOrDefault("BREAK", 0L);
        long closed = slots.getOrDefault("CLOSED_DAY", 0L) + slots.getOrDefault("CLOSURE", 0L);
        if (outside + rest + closed > 0) {
            List<String> parts = new ArrayList<>();
            if (outside > 0) {
                parts.add("영업시간 밖 " + outside + "건");
            }
            if (rest > 0) {
                parts.add("휴게 " + rest + "건");
            }
            if (closed > 0) {
                parts.add("휴무일 " + closed + "건");
            }
            return two("BUSINESS_HOURS", first, "그날 운영시간 밖에 잡힌 예약이 " + (outside + rest + closed) + "건 있습니다(" + String.join(" · ", parts) + ").",
                List.of());
        }
        if (b.unknownDays() > 0) {
            return two("BUSINESS_HOURS", first, "운영시간을 알 수 없는 " + b.unknownDays() + "일(처음 저장한 " + monthDay(b.effectiveFrom())
                + " 전 등)은 영업일 기준에서 뺐습니다.", List.of());
        }
        return one("BUSINESS_HOURS", first);
    }

    private static String monthDay(java.time.LocalDate date) {
        return date.getMonthValue() + "월 " + date.getDayOfMonth() + "일";
    }

    /** 1.5 → 「1.5」, 2.0 → 「2」 (서버가 소수 둘째 자리로 반올림한 값) */
    private static String decimal(double value) {
        return java.math.BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
    }

    /** 정비(P2-E3): 1문장 = 기록 수·교체·거절, 2문장 = 반복 교체 → 거절 후 교체(관찰 5 이상) → 직전 기간 기록 수 비교 순 */
    private static ChartSummary maintenance(ReportResponse r, int days) {
        ReportResponse.Maintenance m = r.maintenance();
        long total = m == null ? 0 : m.byType().values().stream().mapToLong(Long::longValue).sum();
        if (total == 0) {
            return one("MAINTENANCE", "이 기간 정비 기록이 없습니다.");
        }
        String first = "정비 기록 " + total + "건 중 교체가 " + m.byType().getOrDefault("REPLACE", 0L) + "건, 거절이 "
            + m.byType().getOrDefault("DECLINE", 0L) + "건입니다.";
        String second;
        ReportResponse.Recovery d = m.declineFollowUp();
        if (m.repeatReplacements().count() > 0) {
            second = "180일 안에 같은 항목을 다시 교체한 기록이 " + m.repeatReplacements().count() + "건 있어 차량별 정비 이력을 확인해 보세요.";
        } else if (d.observed() >= MIN_BASE) {
            second = "거절 뒤 90일 안 교체로 이어진 경우는 " + d.count() + "건(" + pct(d.rate()) + ")입니다.";
        } else {
            long prev = m.previousByType().values().stream().mapToLong(Long::longValue).sum();
            Comparison c = compareCount("RECORDS", total, prev);
            second = switch (c.direction()) {
                case "UP" -> "직전 " + days + "일보다 정비 기록이 " + Math.abs(c.change().longValue()) + "건 늘었습니다.";
                case "DOWN" -> r.includesToday()
                    ? "직전 " + days + "일보다 정비 기록이 " + Math.abs(c.change().longValue()) + "건 적지만, 오늘이 포함된 기간이라 더 늘 수 있습니다."
                    : "직전 " + days + "일보다 정비 기록이 " + Math.abs(c.change().longValue()) + "건 줄었습니다.";
                default -> "직전 " + days + "일과 정비 기록 수가 비슷합니다.";
            };
        }
        return two("MAINTENANCE", first, second, List.of());
    }

    /** 차종(P2-E3): 모델명 그대로, 제조사·연료 없음을 밝힌다 */
    private static ChartSummary vehicleModels(ReportResponse r) {
        ReportResponse.Vehicles v = r.vehicles();
        if (v == null || v.byModel().isEmpty() || v.byModel().get(0).visits() == 0) {
            return one("VEHICLE_MODELS", "이 기간 방문 기록이 없습니다."); // 외부 기록만 있는 기간도 방문 0
        }
        ReportResponse.ModelCount top = v.byModel().get(0); // 방문 많은 순
        String model = top.model() == null ? "모델명 미입력" : top.model();
        return two("VEHICLE_MODELS", "방문이 가장 많은 차종은 " + model + "(" + top.visits() + "회)입니다.",
            "제조사·연료 정보가 차량 기록에 없어 차종은 입력한 모델명 그대로 묶었습니다.", List.of());
    }

    /** 연식·주행거리 구간(P2-E3): 5건 미만 구간은 숨김, 사례일 뿐 공식 주기·고장률 아님 */
    private static ChartSummary vehicleBands(ReportResponse r) {
        ReportResponse.Vehicles v = r.vehicles();
        if (v == null) {
            return one("VEHICLE_BANDS", "이 기간 교체 기록이 없습니다.");
        }
        if (v.yearBands().isEmpty() && v.mileageBands().isEmpty()) {
            boolean none = v.hiddenYearBands() == 0 && v.unknownYear() == 0 && v.hiddenMileageBands() == 0 && v.unknownMileage() == 0;
            return one("VEHICLE_BANDS", none ? "이 기간 교체 기록이 없습니다." : "구간마다 교체 기록이 5건 미만이라 연식·주행거리별 사례는 보이지 않습니다.");
        }
        String first;
        if (!v.yearBands().isEmpty()) {
            ReportResponse.Band b = largest(v.yearBands());
            first = "교체 기록이 가장 많은 연식 구간은 " + b.from() + "~" + b.to() + "년식(" + b.sample() + "건)입니다.";
        } else {
            ReportResponse.Band b = largest(v.mileageBands());
            first = "교체 기록이 가장 많은 주행거리 구간은 " + (b.from() / 10_000) + "~" + ((b.to() + 1) / 10_000) + "만 km(" + b.sample() + "건)입니다.";
        }
        return two("VEHICLE_BANDS", first, "정비소에 쌓인 사례일 뿐 제조사 권장 주기나 고장률이 아닙니다.", List.of());
    }

    private static ReportResponse.Band largest(List<ReportResponse.Band> bands) {
        ReportResponse.Band best = bands.get(0);
        for (ReportResponse.Band b : bands) {
            if (b.sample() > best.sample()) {
                best = b;
            }
        }
        return best;
    }

    /** 노쇼(2단계): 1문장 = 건수·첫 방문 예정, 2문장 = 30일 방문 회복(관찰 끝난 것만, 5 미만이면 참고) */
    private static ChartSummary noShows(ReportResponse r, boolean hasR6) {
        ReportResponse.NoShows n = r.noShows();
        if (n == null || n.count() == 0) {
            return one("NO_SHOWS", "이 기간 노쇼가 없습니다.");
        }
        String first = "노쇼 " + n.count() + "건 중 첫 방문 예정이던 예약은 " + n.firstVisitPlanned() + "건입니다.";
        ReportResponse.Recovery v = n.visitedWithin30Days();
        String second;
        if (v.observed() == 0) {
            second = "노쇼 뒤 30일이 지난 건이 아직 없어 방문 회복은 판단하지 않습니다.";
        } else if (v.observed() < MIN_BASE) {
            second = "노쇼 뒤 30일 안 다시 방문한 경우는 " + v.count() + "건(관찰 " + v.observed() + "건)이라 참고만 해 주세요.";
        } else {
            second = "노쇼 뒤 30일 안 다시 방문한 경우는 " + v.count() + "건(" + pct(v.rate()) + ")입니다.";
        }
        return two("NO_SHOWS", first, second, hasR6 ? List.of("R6") : List.of());
    }

    private static ChartSummary trend(ReportResponse r, Comparison c, int days) {
        long total = r.reservations().total();
        if (total == 0) {
            return one("TREND", "이 기간 예약 기록이 없습니다.");
        }
        ReportResponse.DayCount peak = null;
        for (ReportResponse.DayCount d : r.byDay()) {
            if (peak == null || d.reservations() > peak.reservations()) {
                peak = d;
            }
        }
        String first = peak == null || peak.reservations() == 0
            ? "이 기간 예약 " + total + "건이 모두 취소됐습니다."
            : "이 기간 예약은 " + total + "건이고, 취소를 뺀 예약이 가장 많았던 날은 " + date(peak.date(), crossesYear(r)) + "(" + peak.reservations() + "건)입니다.";
        long diff = Math.abs(c.change().longValue());
        String second = switch (c.direction()) {
            case "UP" -> "직전 " + days + "일보다 예약이 " + diff + "건 늘었습니다.";
            case "DOWN" -> r.includesToday()
                ? "직전 " + days + "일보다 예약이 " + diff + "건 적지만, 오늘이 포함된 기간이라 더 늘 수 있습니다."
                : "직전 " + days + "일보다 예약이 " + diff + "건 줄었습니다.";
            default -> "직전 " + days + "일과 예약 수가 비슷합니다.";
        };
        return two("TREND", first, second, List.of());
    }

    private static ChartSummary status(ReportResponse r, Comparison cancel, int days) {
        long total = r.reservations().total();
        if (total == 0) {
            return one("STATUS", "이 기간 예약 기록이 없습니다.");
        }
        Map<String, Long> byStatus = r.reservations().byStatus();
        String top = STATUSES.get(0);
        for (String s : STATUSES) {
            if (byStatus.getOrDefault(s, 0L) > byStatus.getOrDefault(top, 0L)) {
                top = s;
            }
        }
        String first = "가장 많은 상태는 「" + STATUS_LABEL.get(top) + "」 " + byStatus.getOrDefault(top, 0L) + "건("
            + pct(r.reservations().byStatusRate().get(top)) + ")입니다.";
        long open = byStatus.getOrDefault("RESERVED", 0L) + byStatus.getOrDefault("IN_PROGRESS", 0L);
        String second = open > 0
            ? "아직 결과가 나지 않은 예약 " + open + "건이 있어 상태 구성은 기간이 지나면 바뀔 수 있습니다."
            : rateSentence("취소율", cancel, days);
        return two("STATUS", first, second, List.of());
    }

    private static ChartSummary weekdayHour(ReportResponse r) {
        long live = r.byWeekdayHour().stream().mapToLong(ReportResponse.WeekdayHourCount::count).sum();
        if (live == 0) {
            return one("WEEKDAY_HOUR", "이 기간 취소를 뺀 예약이 없습니다.");
        }
        ReportResponse.WeekdayHourCount cell = null;
        for (ReportResponse.WeekdayHourCount w : r.byWeekdayHour()) {
            if (cell == null || w.count() > cell.count()) {
                cell = w;
            }
        }
        String first = "예약이 가장 많은 시간대는 " + weekday(cell.weekday()) + " " + cell.hour() + "시(" + cell.count() + "건)입니다.";
        if (live < MIN_BASE) {
            return two("WEEKDAY_HOUR", first, "예약이 " + live + "건뿐이라 요일·시간대 쏠림은 판단하지 않습니다.", List.of());
        }
        ReportResponse.WeekdayCount day = null;
        for (ReportResponse.WeekdayCount w : r.byWeekday()) {
            if (day == null || w.count() > day.count()) {
                day = w;
            }
        }
        return two("WEEKDAY_HOUR", first, "요일로는 " + weekday(day.weekday()) + "이 " + day.count() + "건으로 가장 많습니다.", List.of());
    }

    private static ChartSummary visits(ReportResponse r, Comparison returning, int days) {
        ReportResponse.Visits v = r.visits();
        if (v.visits() == 0) {
            return one("VISITS", "이 기간 방문 기록이 없습니다.");
        }
        String first = "방문 고객 " + v.visitedCustomers() + "명 중 " + v.returningCustomers() + "명은 이전에도 방문한 고객입니다.";
        return two("VISITS", first, rateSentence("재방문 고객 비율", returning, days), List.of());
    }

    private static ChartSummary contacts(ReportResponse r, Comparison reserved, int days, boolean hasR3) {
        ReportResponse.Contacts c = r.contacts();
        if (c.total() == 0) {
            return one("CONTACTS", "이 기간 연락 기록이 없습니다.");
        }
        String top = RESULTS.get(0);
        for (String s : RESULTS) {
            if (c.byResult().getOrDefault(s, 0L) > c.byResult().getOrDefault(top, 0L)) {
                top = s;
            }
        }
        String first = "연락 결과 중 가장 많은 것은 「" + RESULT_LABEL.get(top) + "」 " + c.byResult().getOrDefault(top, 0L) + "건입니다.";
        if (hasR3) {
            return two("CONTACTS", first, "부재·연락함 뒤 예약이 확인되지 않은 고객이 있어 다시 연락할지 확인해 보세요.", List.of("R3"));
        }
        return two("CONTACTS", first, rateSentence("「예약함」 비율", reserved, days), List.of());
    }

    private static ChartSummary canceledNotRebooked(ReportResponse r, boolean hasR2) {
        long count = r.canceledNotRebooked().count();
        if (count == 0) {
            return one("CANCELED_NOT_REBOOKED", "취소 뒤 다시 예약·방문이 확인되지 않은 차량은 없습니다.");
        }
        return two("CANCELED_NOT_REBOOKED", "취소 뒤 예약·방문이 확인되지 않은 차량이 " + count + "대 있습니다.",
            "같은 정비 목적의 재예약인지는 기록만으로 알 수 없어 차량별로 방문 일정을 확인해 보세요.", hasR2 ? List.of("R2") : List.of());
    }

    private static ChartSummary cancellations(ReportResponse r, boolean hasR10) {
        ReportResponse.Cancellations c = r.cancellations();
        List<String> ids = hasR10 ? List.of("R10") : List.of();
        if (c.withTime() + c.withoutTime() == 0) {
            return one("CANCELLATIONS", "이 기간 취소된 예약이 없습니다.");
        }
        if (c.withTime() == 0) {
            ReportResponse.ChartSummary only = one("CANCELLATIONS", "취소 시각이 기록되기 전의 취소만 있어 취소 시점과 재예약은 판단하지 않습니다.");
            return new ReportResponse.ChartSummary(only.chart(), only.sentences(), ids);
        }
        String top = LEADS.get(0);
        for (String l : LEADS) {
            if (c.leadTime().getOrDefault(l, 0L) > c.leadTime().getOrDefault(top, 0L)) {
                top = l;
            }
        }
        String first = "취소 시각이 기록된 " + c.withTime() + "건 중 " + LEAD_LABEL.get(top) + " 취소가 " + c.leadTime().getOrDefault(top, 0L)
            + "건으로 가장 많습니다.";
        String second = c.withTime() < MIN_BASE
            ? "시각이 기록된 취소가 " + c.withTime() + "건뿐이라 14일 안 재예약 비율은 참고만 해 주세요."
            : "취소 뒤 14일 안에 같은 차량이 다시 예약한 경우는 " + c.rebookedWithin14Days() + "건(" + pct(c.rebookedWithin14DaysRate()) + ")입니다.";
        return two("CANCELLATIONS", first, second, ids);
    }

    private static ChartSummary items(ReportResponse r) {
        ReportResponse.ItemCount top = null;
        long declined = 0;
        for (ReportResponse.ItemCount i : r.byItem()) {
            if (top == null || i.total() > top.total()) {
                top = i;
            }
            declined += i.byType().getOrDefault("DECLINE", 0L);
        }
        if (top == null || top.total() == 0) {
            return one("ITEMS", "이 기간 정비 기록이 없습니다.");
        }
        String first = "기록이 가장 많은 항목은 " + name(top.name()) + "(" + top.total() + "건)입니다.";
        String second = declined > 0
            ? "고객이 거절한 기록이 " + declined + "건 있어 다음 방문 때 다시 안내할지 확인해 보세요."
            : "이 기간 거절 기록은 없습니다.";
        return two("ITEMS", first, second, List.of());
    }

    private static ChartSummary assignees(ReportResponse r) {
        List<ReportResponse.AssigneeCount> list = r.byAssignee();
        long sum = list.stream().mapToLong(ReportResponse.AssigneeCount::reservations).sum();
        if (list.isEmpty() || sum == 0) {
            return one("ASSIGNEES", "이 기간 담당이 배정된 예약이 없습니다.");
        }
        ReportResponse.AssigneeCount top = list.get(0); // ReportService가 많은 순으로 정렬해 준다
        String first = list.size() == 1
            ? "이 기간 예약(취소 제외)은 모두 " + name(top.name()) + "에게 배정됐습니다."
            : "배정이 가장 많은 담당은 " + name(top.name()) + "(" + top.reservations() + "건, " + pct(ReportService.rate(top.reservations(), sum)) + ")입니다.";
        return two("ASSIGNEES", first, "배정 건수는 소요 시간·난이도를 반영하지 않아 업무 평가에는 쓰지 않습니다.", List.of());
    }

    /** 비율 비교 문장. 비교할 수 없으면 증감을 말하지 않는다 */
    static String rateSentence(String label, Comparison c, int days) {
        if (c == null || !c.comparable()) {
            return "비교할 기록이 적어 " + label + " 변화는 판단하지 않습니다."; // 이번·직전 어느 쪽 분모든 5 미만이면(PR 자가 점검)
        }
        String prev = pct((Double) c.previous());
        String cur = pct((Double) c.current());
        return switch (c.direction()) {
            case "UP" -> label + "이 직전 " + days + "일 " + prev + "에서 " + cur + "로 높아졌습니다.";
            case "DOWN" -> label + "이 직전 " + days + "일 " + prev + "에서 " + cur + "로 낮아졌습니다.";
            default -> label + "은 직전 " + days + "일과 비슷합니다(" + cur + ").";
        };
    }

    /** 0.125 → 「12.5%」, 0.4 → 「40%」 */
    static String pct(Double rate) {
        if (rate == null) {
            return "—";
        }
        double v = Math.round(rate * 1000) / 10.0;
        return (v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v)) + "%";
    }

    /** 기간이 해를 넘으면(예: 1년 버튼) 같은 월·일이 두 번 있을 수 있어 연도를 붙인다 */
    private static String date(LocalDate d, boolean withYear) {
        return (withYear ? d.getYear() + "년 " : "") + d.getMonthValue() + "월 " + d.getDayOfMonth() + "일";
    }

    private static boolean crossesYear(ReportResponse r) {
        return r.period().from().getYear() != r.period().to().getYear();
    }

    private static String weekday(String name) {
        return WEEKDAY[DayOfWeek.valueOf(name).getValue() - 1];
    }

    private static String name(String name) {
        return name == null || name.isBlank() ? "(이름 없음)" : name;
    }

    private static ChartSummary one(String chart, String sentence) {
        return new ChartSummary(chart, List.of(sentence), List.of());
    }

    private static ChartSummary two(String chart, String first, String second, List<String> ids) {
        return new ChartSummary(chart, List.of(first, second), ids);
    }
}
