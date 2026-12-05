package com.wanted.chagok.screen.target.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * API 57 오늘 운영 브리핑 응답 (P1-보완 04, 사장 전용, 계약 chagok-docs#317 issuecomment-7344348004 + P2-E2 확장 chagok-docs#335
 * issuecomment-7406155741). 값만 담는다 — 판정은 {@code BriefingService}와 각 도메인 {@code api}가 한다. 연락처는 싣지 않는다(이름·차량번호만,
 * 상세는 기존 화면). P2-E2 확장은 더하기만 했다({@code today}·{@code topTask}·{@code inventory}·{@code slots.days[].closed}, 업무 7종).
 *
 * @param date                  오늘 (Asia/Seoul)
 * @param today                 오늘 예약 상태별 건수·오늘 연락 수 (P2-E2 확장 1장)
 * @param tasks                 업무 종류별 한 줄, 우선순위 순(0건도 싣는다)
 * @param topTask               {@code tasks} 순서대로 {@code count} &gt; 0인 첫 업무의 key({@code TODAY_RESERVATIONS} 제외), 모두 0이면 null (확장 3장)
 * @param distinctCustomerCount 도래·임박 미연락·연락 후 미예약·취소 후 미재예약·노쇼 후 미예약 고객의 합집합 수(「오늘 확인할 고객 n명」)
 * @param inventory             사용 중 부품의 품목 수·품절·부족 (확장 4장)
 * @param slots                 내일부터 7일의 등록 예약 수(예약 공백, 「예약 가능」이 아님)
 */
public record BriefingResponse(LocalDate date, Today today, List<Task> tasks, String topTask, int distinctCustomerCount,
                               Inventory inventory, Slots slots) {

    /**
     * @param byStatus 예약 시각이 오늘인 예약의 상태별 건수, 5개 상태(RESERVED·IN_PROGRESS·COMPLETED·CANCELED·NO_SHOW) 모두(0 포함)
     * @param contacts 연락 시각이 오늘인 연락 기록 수(결과 무관)
     */
    public record Today(Map<String, Integer> byStatus, int contacts) {
    }

    /**
     * @param key         업무 종류(PAST_DUE_RESERVATION·DUE_NOT_CONTACTED·SOON_NOT_CONTACTED·CONTACTED_NO_RESERVATION·
     *                    CANCELED_NOT_REBOOKED·NO_SHOW_NOT_FOLLOWED·TODAY_RESERVATIONS)
     * @param count       업무 건수
     * @param targetCount 중복을 뺀 대상 수(단위는 {@code unit}). RESERVATION 단위는 예약 건수와 같고, TODAY_RESERVATIONS만 0
     *                    (건수만 보이고 대상 목록 없음 — PM 확정 chagok-docs#315 issuecomment-7365068668)
     * @param unit        RESERVATION·VEHICLE·CUSTOMER
     * @param reason      판정 규칙 문구(서버 고정)
     * @param items       대상 목록, 최대 20
     */
    public record Task(String key, int count, int targetCount, String unit, String reason, List<TaskItem> items) {
    }

    /**
     * @param reservationId 예약 기준 업무(처리 필요)일 때만, 아니면 null
     * @param vehicleId     차량. 고객 기준 업무(연락 후 미예약)면 그 고객의 첫 활성 차량
     * @param date          그 업무의 기준 날짜(예약 날짜·다음 정비일·연락일·취소·노쇼된 예약의 날짜)
     */
    public record TaskItem(Long reservationId, long customerId, String customerName, Long vehicleId, String plateNumber,
                           LocalDate date) {
    }

    /**
     * @param total 사용 중(active) 부품 품목 수
     * @param out   그 가운데 75 {@code stockStatus} = OUT(품절)
     * @param low   그 가운데 LOW(부족)
     */
    public record Inventory(long total, long out, long low) {
    }

    /**
     * @param days   내일부터 7일의 날짜별 등록 예약 수(취소 제외)
     * @param lowest 휴무가 아닌 날 가운데 가장 적은 날짜들. 7일이 모두 휴무면 빈 배열
     * @param hint   도래 미연락 차량이 있을 때만 「예약이 적은 날」 안내 문구, 없으면 null
     */
    public record Slots(List<Day> days, List<LocalDate> lowest, String hint) {
    }

    /**
     * @param closed 운영시간을 설정한 정비소에서 정기 휴무 요일 또는 임시 휴무 날짜면 true. 미설정이면 늘 false (확장 5장)
     */
    public record Day(LocalDate date, int count, boolean closed) {
    }
}
