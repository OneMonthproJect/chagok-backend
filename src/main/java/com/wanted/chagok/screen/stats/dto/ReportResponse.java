package com.wanted.chagok.screen.stats.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * API 58 운영 분석 응답 (P1-보완 04, 사장 전용, 계약 chagok-docs#317 issuecomment-7344348004). 값만 담는다 — 산식은 {@code ReportService}.
 * 분모가 0인 비율은 {@code null}(0%가 아님). 고객 수·차량 수·예약 건수·방문 횟수·기록 건수는 서로 다른 칸이다.
 *
 * @param sampleSufficient 기간 예약(취소 제외)이 10건 이상이면 true — false면 경향 제안(R4·R5)을 만들지 않는다
 */
public record ReportResponse(
    Period period,
    Period previousPeriod,
    boolean sampleSufficient,
    Reservations reservations,
    List<DayCount> byDay,
    List<WeekdayCount> byWeekday,
    List<HourCount> byHour,
    List<WeekdayHourCount> byWeekdayHour,
    Visits visits,
    Contacts contacts,
    CanceledNotRebooked canceledNotRebooked,
    List<AssigneeCount> byAssignee,
    List<ItemCount> byItem,
    List<Suggestion> suggestions) {

    public record Period(LocalDate from, LocalDate to, int days) {
    }

    /**
     * @param total          기간 안 예약 시각인 예약(모든 상태)
     * @param byStatus       상태 → 건수(5개 상태 모두, 0 포함)
     * @param byStatusRate   상태 → 건수 / total(0~1). total 0이면 값이 null
     * @param cancelRate     취소 / total. total 0이면 null
     * @param noShowRate     노쇼 / (지난 예약 중 취소 아닌 것). 분모 0이면 null
     * @param previousTotal  이전 기간 total
     * @param previousCanceled 이전 기간 취소 건수
     * @param totalChange    total − previousTotal (이전 기간 대비 차이)
     */
    public record Reservations(long total, Map<String, Long> byStatus, Map<String, Double> byStatusRate, Double cancelRate,
                               Double noShowRate, long previousTotal, long previousCanceled, long totalChange) {
    }

    /** 날짜별 추이(기간의 모든 날짜, 0 포함). @param reservations 취소 제외 예약, @param canceled 취소 예약 */
    public record DayCount(LocalDate date, long reservations, long canceled) {
    }

    /** 요일×시(時) 예약 수(취소 제외, 0인 칸은 싣지 않음) — 히트맵 재료 */
    public record WeekdayHourCount(String weekday, int hour, long count) {
    }

    /** @param days 기간 안 그 요일 날짜 수(영업일 데이터 없음 — 휴무일 포함), @param average count / days, days 0이면 null */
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
     * @param contactedCustomers 기간 안 연락한 고객 수
     * @param convertedCustomers 그중 연락 뒤 14일 안 그 고객 차량에 예약이 새로 생긴 고객 수
     * @param conversionRate     converted / contacted. contacted 0이면 null
     * @param activeNotConvertedCustomers 연락했지만 아직 예약이 확인되지 않은 활성 고객 수(제안 R3, 익명화·비활성 제외)
     */
    public record Contacts(long total, Map<String, Long> byResult, Map<String, Double> byResultRate, long contactedCustomers,
                           long convertedCustomers, Double conversionRate, long activeNotConvertedCustomers) {
    }

    /** 활성 고객의 활성 차량만(57과 같은 정의). @param items 최대 20(최근 취소 예약 순) */
    public record CanceledNotRebooked(long count, List<CanceledItem> items) {
    }

    public record CanceledItem(long vehicleId, String plateNumber, long customerId, String customerName, LocalDate canceledReservationDate) {
    }

    /** 담당 배정 건수(평가 아님). @param reservations 취소 제외 예약, @param completed 방문 완료 */
    public record AssigneeCount(long staffId, String name, long reservations, long completed) {
    }

    /** 기록일이 기간 안인 정비 기록 수(방문 수 아님). @param byType 구분 → 건수 */
    public record ItemCount(long itemId, String name, long total, Map<String, Long> byType) {
    }

    /**
     * 규칙 기반 제안(R2~R5). 조건이 풀리면 다시 조회할 때 사라진다(저장 없음).
     *
     * @param id       R2·R3·R4·R5
     * @param evidence 근거 수치(키 → 값)
     * @param link     이동할 화면 키(CANCELED_LIST·CONTACTED_LIST·CALENDAR·HOME)
     */
    public record Suggestion(String id, String message, Map<String, Object> evidence, String link) {
    }
}
