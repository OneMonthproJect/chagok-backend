package com.wanted.chagok.screen.stats.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * API 58 운영 분석 응답 (P1-보완 04, 사장 전용, 계약 chagok-docs#317 issuecomment-7344348004). 값만 담는다 — 산식은 {@code ReportService}.
 * 분모가 0인 비율은 {@code null}(0%가 아님). 고객 수·차량 수·예약 건수·방문 횟수·기록 건수는 서로 다른 칸이다.
 * 「표본 적음(n건)」(분모 5건 미만, PM 결정 5장 ①)은 화면이 각 비율의 분모 칸으로 표시한다: 상태별·취소율 = {@code total},
 * 노쇼율 = {@code pastReservations}, 재방문율 = {@code visitedCustomers}, 연락 결과 비율 = {@code contacts.total}.
 */
public record ReportResponse(
    Period period,
    Period previousPeriod,
    Reservations reservations,
    List<DayCount> byDay,
    List<WeekdayCount> byWeekday,
    List<HourCount> byHour,
    List<WeekdayHourCount> byWeekdayHour,
    Visits visits,
    Contacts contacts,
    CanceledNotRebooked canceledNotRebooked,
    Cancellations cancellations,
    List<AssigneeCount> byAssignee,
    List<ItemCount> byItem,
    List<Suggestion> suggestions,
    boolean includesToday,
    List<Comparison> comparison,
    List<ChartSummary> summaries,
    List<OutcomeCell> byWeekdayHourOutcome,
    NoShows noShows,
    Maintenance maintenance,
    List<AssigneeLoad> assigneeLoads,
    Vehicles vehicles,
    CancelReasons cancelReasons,
    ContactReservations contactReservations,
    BusinessHours businessHours) {

    /** E1 연동 전 모양(시험·기존 호출) — {@code businessHours}는 「운영시간 미설정」 */
    public ReportResponse(Period period, Period previousPeriod, Reservations reservations, List<DayCount> byDay, List<WeekdayCount> byWeekday,
                          List<HourCount> byHour, List<WeekdayHourCount> byWeekdayHour, Visits visits, Contacts contacts,
                          CanceledNotRebooked canceledNotRebooked, Cancellations cancellations, List<AssigneeCount> byAssignee,
                          List<ItemCount> byItem, List<Suggestion> suggestions, boolean includesToday, List<Comparison> comparison,
                          List<ChartSummary> summaries, List<OutcomeCell> byWeekdayHourOutcome, NoShows noShows, Maintenance maintenance,
                          List<AssigneeLoad> assigneeLoads, Vehicles vehicles, CancelReasons cancelReasons,
                          ContactReservations contactReservations) {
        this(period, previousPeriod, reservations, byDay, byWeekday, byHour, byWeekdayHour, visits, contacts, canceledNotRebooked, cancellations,
            byAssignee, byItem, suggestions, includesToday, comparison, summaries, byWeekdayHourOutcome, noShows, maintenance, assigneeLoads,
            vehicles, cancelReasons, contactReservations, BusinessHours.NOT_CONFIGURED);
    }

    /** P2-E2 3단계 전 모양(시험·기존 호출) — 새 두 필드는 빈 값 */
    public ReportResponse(Period period, Period previousPeriod, Reservations reservations, List<DayCount> byDay, List<WeekdayCount> byWeekday,
                          List<HourCount> byHour, List<WeekdayHourCount> byWeekdayHour, Visits visits, Contacts contacts,
                          CanceledNotRebooked canceledNotRebooked, Cancellations cancellations, List<AssigneeCount> byAssignee,
                          List<ItemCount> byItem, List<Suggestion> suggestions, boolean includesToday, List<Comparison> comparison,
                          List<ChartSummary> summaries, List<OutcomeCell> byWeekdayHourOutcome, NoShows noShows, Maintenance maintenance,
                          List<AssigneeLoad> assigneeLoads, Vehicles vehicles) {
        this(period, previousPeriod, reservations, byDay, byWeekday, byHour, byWeekdayHour, visits, contacts, canceledNotRebooked, cancellations,
            byAssignee, byItem, suggestions, includesToday, comparison, summaries, byWeekdayHourOutcome, noShows, maintenance, assigneeLoads,
            vehicles, CancelReasons.EMPTY, ContactReservations.EMPTY, BusinessHours.NOT_CONFIGURED);
    }

    /**
     * 취소 사유 구성 (P2-E2 3단계, 지표 #28). 대상은 기간 안 예약 시각인 취소({@code reservations.byStatus.CANCELED}와 같은 집합).
     * 사유는 선택값이라 고르지 않았거나 기능 전 취소는 {@code notRecorded}.
     *
     * @param canceled    취소 건수
     * @param recorded    사유가 있는 취소
     * @param notRecorded 사유가 없는 취소(「미입력」)
     * @param byReason    사유 5개 → 건수(0 포함): CUSTOMER_SCHEDULE·DONE_ELSEWHERE·NOT_NEEDED·SHOP_SCHEDULE·OTHER
     */
    public record CancelReasons(long canceled, long recorded, long notRecorded, Map<String, Long> byReason) {
        public static final CancelReasons EMPTY = new CancelReasons(0, 0, 0, Map.of());
    }

    /**
     * 연락 → 예약 연결 (P2-E2 3단계, 지표 #37·#38). 기간 안 결과 「예약함」 연락 중 그 연락에서 바로 등록한 예약(API 16 {@code contactLogId})이
     * 있는 것. 연결 기능 전 기록·연결하지 않고 따로 등록한 예약은 세지 않는다 — 전환율이 아니라 「연결된 기록」 수다.
     *
     * @param reservedContacts 기간 안 「예약함」 연락 기록 수(분모)
     * @param linked           그중 예약이 연결된 것
     * @param linkedRate       linked / reservedContacts (분모 0이면 null)
     * @param visited          연결 예약이 방문 완료(COMPLETED)
     * @param pending          연결 예약이 아직 예약·진행중(결과 대기)
     */
    public record ContactReservations(long reservedContacts, long linked, Double linkedRate, long visited, long pending) {
        public static final ContactReservations EMPTY = new ContactReservations(0, 0, null, 0, 0);
    }

    public record Period(LocalDate from, LocalDate to, int days) {
    }

    /**
     * @param total          기간 안 예약 시각인 예약(모든 상태)
     * @param byStatus       상태 → 건수(5개 상태 모두, 0 포함)
     * @param byStatusRate   상태 → 건수 / total(0~1). total 0이면 값이 null
     * @param cancelRate     취소 / total. total 0이면 null
     * @param noShowRate     노쇼 / pastReservations. 분모 0이면 null
     * @param pastReservations 노쇼율 분모 — 예약 시각이 지난 예약 중 취소 아닌 것
     * @param previousTotal  이전 기간 total
     * @param previousCanceled 이전 기간 취소 건수
     * @param totalChange    total − previousTotal (이전 기간 대비 차이)
     */
    public record Reservations(long total, Map<String, Long> byStatus, Map<String, Double> byStatusRate, Double cancelRate,
                               Double noShowRate, long pastReservations, long previousTotal, long previousCanceled, long totalChange) {
    }

    /** 날짜별 추이(기간의 모든 날짜, 0 포함). @param reservations 취소 제외 예약, @param canceled 취소 예약 */
    public record DayCount(LocalDate date, long reservations, long canceled) {
    }

    /** 요일×시(時) 예약 수(취소 제외, 0인 칸은 싣지 않음) — 히트맵 재료 */
    public record WeekdayHourCount(String weekday, int hour, long count) {
    }

    /** @param days 기간 안 그 요일 날짜 수(휴무일 포함 — 영업일 기준은 {@link BusinessHours#byWeekday}), @param average count / days, days 0이면 null */
    public record WeekdayCount(String weekday, long count, int days, Double average) {
    }

    public record HourCount(int hour, long count) {
    }

    /** @param returningRate 재방문 고객 / 방문 고객(30과 같은 정의). 방문 고객 0이면 null */
    public record Visits(long visits, long visitedVehicles, long visitedCustomers, long returningCustomers, Double returningRate) {
    }

    /**
     * @param total              기간 안 연락 기록 수
     * @param byResult           결과 → 건수(6개 모두, 0 포함)
     * @param byResultRate       결과 → 건수 / total(0~1). total 0이면 값이 null
     * @param contactedCustomers 기간 안 연락한 고객 수. 연락 → 예약 전환율은 산정하지 않는다(PM 결정 5장 ④ — 예약함 비율만)
     */
    public record Contacts(long total, Map<String, Long> byResult, Map<String, Double> byResultRate, long contactedCustomers,
                           Recovery absentFollowUp) {
    }

    /** 활성 고객의 활성 차량만(57과 같은 정의). @param items 최대 20(최근 취소 예약 순) */
    public record CanceledNotRebooked(long count, List<CanceledItem> items) {
    }

    public record CanceledItem(long vehicleId, String plateNumber, long customerId, String customerName, LocalDate canceledReservationDate) {
    }

    /**
     * 취소 시각(㉑ {@code canceled_at}) 기준 지표 (계약 chagok-docs#317 issuecomment-7371208653). 대상 = 기간 안 예약 시각의 취소 예약
     * ({@code reservations.byStatus.CANCELED}와 같은 집합). 취소 시각이 없는 취소({@code withoutTime})는 아래 지표에서 뺀다.
     *
     * @param rebookedWithin14DaysRate 분모 {@code withTime}, 0이면 null. 5건 미만의 「표본 적음(n건)」 표시는 화면이 한다
     * @param leadTime                 예약 날짜 − 취소 날짜: {@code SAME_DAY}(0 이하)·{@code D1_2}·{@code D3_7}·{@code D8_PLUS}
     */
    public record Cancellations(long withTime, long withoutTime, long rebookedWithin14Days, Double rebookedWithin14DaysRate,
                                Map<String, Long> leadTime, Recovery visitedWithin30Days, long repeatVehicles) {
    }

    /** 담당 배정 건수(평가 아님). @param reservations 취소 제외 예약, @param completed 방문 완료 */
    public record AssigneeCount(long staffId, String name, long reservations, long completed) {
    }

    /** 기록일이 기간 안인 정비 기록 수(방문 수 아님). @param byType 구분 → 건수 */
    public record ItemCount(long itemId, String name, long total, Map<String, Long> byType) {
    }

    /**
     * 제안 — 사실 기반 R2·R3(PM 결정 5장 ⑥)과 P2-E2 2단계 R6·R7·R8·R9·R13(우선순위 순, 판단 규칙은 대안 2개를 {@code evidence.alternatives}에).
     * 조건이 풀리면 다시 조회할 때 사라진다(저장 없음).
     *
     * @param id       R2(취소 후 미재예약)·R3(연락 후 미예약 — 57 목록 건수와 같음)·R6·R7·R8·R9·R13
     * @param evidence 근거 수치(R2 {@code vehicles}, R3 {@code customers})
     * @param link     이동할 화면 키(CANCELED_LIST·CONTACTED_LIST·NO_SHOW_LIST·UPCOMING·RESERVATIONS_TAB·WORK_TAB)
     */
    public record Suggestion(String id, String message, Map<String, Object> evidence, String link) {
    }

    /**
     * 직전 같은 길이 기간과 비교 (P2-E2 1단계, 계약 chagok-docs#335 issuecomment-7372537183).
     *
     * @param key          RESERVATIONS·CANCEL_RATE·NO_SHOW_RATE·VISITS·RETURNING_RATE·CONTACTS·RESERVED_RESULT_RATE
     * @param unit         COUNT(건수·명수) 또는 RATE(0~1)
     * @param current      이번 값 — RATE는 분모 0이면 null
     * @param currentBase  RATE의 분모(COUNT는 값 자체)
     * @param change       current − previous, 어느 쪽이든 null이면 null
     * @param comparable   RATE = 두 분모 모두 5 이상이고 값이 있음, COUNT = 항상 true
     * @param direction    UP·DOWN·SAME(RATE |change| ≥ 0.05, COUNT |change| ≥ 2일 때만 UP·DOWN). comparable false면 null
     */
    public record Comparison(String key, String unit, Number current, Number previous, long currentBase, long previousBase,
                             Number change, boolean comparable, String direction) {
    }

    /**
     * 차트별 요약 1~2문장 — 서버가 규칙·문장 틀로 만든다(생성형 AI 없음, 같은 데이터면 같은 문장). 데이터 0건이면 한 문장.
     *
     * @param chart         TREND·STATUS·WEEKDAY_HOUR·VISITS·CONTACTS·CANCELED_NOT_REBOOKED·CANCELLATIONS·ITEMS·ASSIGNEES·NO_SHOWS(2단계)
     * @param suggestionIds 관련 제안 id(R2·R3·R6) — 화면은 「확인하기」로 잇는다
     */
    public record ChartSummary(String chart, List<String> sentences, List<String> suggestionIds) {
    }

    /**
     * 회복 지표 (P2-E2 2단계, 계약 chagok-docs#335 issuecomment-7373056467). 관찰 기간이 끝난 대상만 분모로 센다 — 아직 끝나지 않은 대상은
     * {@code pending}으로 따로 두고 미회복으로 보지 않는다.
     *
     * @param rate count / observed, observed 0이면 null(5 미만의 「표본 적음」은 화면)
     */
    public record Recovery(long observed, long count, Double rate, long pending) {
    }

    /** 요일×시(時) 칸의 예약 결과(취소 포함, 0인 칸은 싣지 않음) — 취소·노쇼 히트맵 재료(#25) */
    public record OutcomeCell(String weekday, int hour, long total, long canceled, long noShow) {
    }

    /**
     * 노쇼 분석 (#11·#32~#36) — 취소와 합치지 않는다. 고객의 방문 의사·신뢰도를 판정하지 않고, 손실 시간·금액은 계산하지 않는다.
     *
     * @param count             기간 안 노쇼 예약 수(= {@code reservations.byStatus.NO_SHOW})
     * @param firstVisitPlanned 예약 시각 전에 그 차량 방문 기록이 없던 노쇼
     * @param repeatVehicles    오늘 기준 최근 12개월 노쇼 2회 이상 차량 수(정비소 전체, B2a와 같은 기간)
     * @param slotReused        같은 시각·같은 담당의 다른 방문 완료 예약이 있는 노쇼
     * @param notRecovered      노쇼 날짜 + 14일이 지났는데 그 뒤 재예약(등록)·방문·연락이 하나도 없는 활성 고객의 활성 차량(R6 재료)
     */
    public record NoShows(long count, long firstVisitPlanned, long repeatVehicles, Recovery contactedWithin7Days,
                          Recovery rebookedWithin14Days, Recovery visitedWithin30Days, long slotReused, NoShowNotRecovered notRecovered) {
    }

    /** @param items 최대 20(최근 노쇼 순) */
    public record NoShowNotRecovered(long count, List<NoShowItem> items) {
    }

    public record NoShowItem(long vehicleId, String plateNumber, long customerId, String customerName, LocalDate noShowDate) {
    }

    /**
     * 정비 분석 (P2-E3 #40~#42, 계약 chagok-docs#335 issuecomment-7381693062). 기록 수이고 방문 수가 아니다.
     *
     * @param byType          기록일이 기간 안인 구분별 기록 수(REPLACE·INSPECT·EXTERNAL·DECLINE, 0 포함)
     * @param previousByType  직전 같은 길이 기간의 같은 값
     * @param declineFollowUp 기간 안 거절 중 90일 안 같은 차량·항목 교체(관찰 끝난 것만 분모)
     */
    public record Maintenance(Map<String, Long> byType, Map<String, Long> previousByType, RepeatReplacements repeatReplacements,
                              Recovery declineFollowUp) {
    }

    /** #41 기간 안 교체 중 같은 차량·항목의 직전 교체가 180일 안에 있던 것. @param items 최대 20(활성 고객의 활성 차량, 최근 순) */
    public record RepeatReplacements(long count, long vehicles, List<RepeatItem> items) {
    }

    public record RepeatItem(long vehicleId, String plateNumber, String itemName, LocalDate previousDate, LocalDate date) {
    }

    /**
     * #43 담당별 예약 부하(취소 제외) — 평가·순위가 아니다. 일정 겹침은 판단하지 않는다(겹침은 16·19가 막는다, D-21 개정).
     *
     * @param peakDate  예약이 가장 많은 날(같으면 이른 날), 예약이 없으면 null
     * @param byWeekday 요일 → 예약 수(7개 모두, 0 포함)
     */
    public record AssigneeLoad(long staffId, String name, long reserved, long inProgress, long completed, long noShow, LocalDate peakDate,
                               long peakCount, Map<String, Long> byWeekday) {
    }

    /**
     * 차량 분석 (#44~#46). 차량 표에 제조사·연료가 없어 {@code makerFuel}은 항상 NOT_AVAILABLE. 차종은 입력한 모델명 그대로(null = 미입력).
     * 연식·주행거리 구간은 교체 기록 5건 미만이면 싣지 않고 {@code hidden…}에 센다. 공식 교체 주기·고장률이 아니다.
     *
     * @param otherVisits 상위 10개 밖 차종의 방문 합
     * @param top         전체 기간 누적 방문 많은 차량 최대 10(활성 고객의 활성 차량)
     */
    public record Vehicles(List<ModelCount> byModel, long otherVisits, List<Band> yearBands, long hiddenYearBands, long unknownYear,
                           List<Band> mileageBands, long hiddenMileageBands, long unknownMileage, List<TopVehicle> top, String makerFuel) {
    }

    /** @param visits 기간 안 방문(외부만 있는 날 제외, 차량·날짜 단위) @param records 기간 안 기록 수 */
    public record ModelCount(String model, long vehicles, long visits, long records) {
    }

    /** 구간 [from, to] (연식은 연도, 주행거리는 km), @param sample 구간 교체 기록 수 */
    public record Band(int from, int to, long sample, List<BandItem> items) {
    }

    public record BandItem(long itemId, String name, long count) {
    }

    public record TopVehicle(long vehicleId, String plateNumber, String model, long visits, long records, LocalDate lastVisit) {
    }

    /**
     * 영업시간 기준 (E1 연동, chagok-backend#233) — 위 칸의 뜻은 그대로 두고 더하기만 한다. 날짜마다 <b>그날 적용된</b> 운영시간으로 본다
     * (지금 운영시간으로 지난 날짜를 판정하지 않음). 운영시간을 처음 저장한 날({@code effectiveFrom}) 전 날짜는 「모름」이라 영업일 칸에서 뺀다.
     * 예약 판정은 16·19와 같은 한 곳(30분 칸 시작 시각, 임시 휴무 → 정기 휴무 → 영업시간 밖 → 휴게). 가동률·예약 가능 수는 계산하지 않는다(수용량 없음).
     *
     * @param configured         운영시간을 한 번이라도 저장했는가({@code effectiveFrom != null})
     * @param effectiveFrom      운영시간을 처음 저장한 날(69와 같은 값). 미설정이면 null
     * @param knownDays          기간 중 그날 운영시간을 아는 날 수
     * @param unknownDays        기간 중 모르는 날 수({@code period.days − knownDays}) — 처음 저장 전, 이력 값을 읽지 못한 날. 미설정이면 기간 전체
     * @param openDays           아는 날 중 영업일 수
     * @param regularClosedDays  아는 날 중 정기 휴무 요일 수(임시 휴무와 겹치면 임시 휴무로 센다)
     * @param closureDays        아는 날 중 임시 휴무 수
     * @param reservationsBySlot 기간 안 예약 시각인 예약(취소 제외, 응답 최상위 {@link ReportResponse#byWeekday()}의 {@code count} 합과 같다)의
     *                           그날 운영시간 판정 6개 → 건수(0 포함): IN_HOURS · BREAK · OUTSIDE_HOURS · CLOSED_DAY · CLOSURE · UNKNOWN.
     *                           미설정이면 전부 UNKNOWN
     * @param byWeekday          7개(MONDAY~SUNDAY), 영업일만 센 요일별 평균
     * @param openHours          요일×시 중 영업한 날이 하루라도 있는 칸만 {@code {weekday, hour, openDays}} — 그 시(時)의 정시·30분 칸 중 하나라도 영업이면 연 것
     */
    public record BusinessHours(boolean configured, LocalDate effectiveFrom, int knownDays, int unknownDays, int openDays,
                                int regularClosedDays, int closureDays, Map<String, Long> reservationsBySlot,
                                List<BusinessWeekday> byWeekday, List<OpenHour> openHours) {
        /** {@code reservationsBySlot} 키, 이 순서로 싣는다 */
        public static final List<String> SLOTS = List.of("IN_HOURS", "BREAK", "OUTSIDE_HOURS", "CLOSED_DAY", "CLOSURE", "UNKNOWN");
        public static final BusinessHours NOT_CONFIGURED = new BusinessHours(false, null, 0, 0, 0, 0, 0,
            java.util.Collections.unmodifiableMap(zeroSlots()), List.of(), List.of());

        public static Map<String, Long> zeroSlots() {
            Map<String, Long> slots = new java.util.LinkedHashMap<>();
            SLOTS.forEach(k -> slots.put(k, 0L));
            return slots;
        }
    }

    /** @param openDays 기간 중 그 요일 영업일 수, @param count 그 영업일들의 예약(취소 제외, 시각 무관), @param average count / openDays, 0이면 null */
    public record BusinessWeekday(String weekday, int openDays, long count, Double average) {
    }

    /** @param openDays 그 요일·시(時)에 영업한 날 수 */
    public record OpenHour(String weekday, int hour, int openDays) {
    }
}
