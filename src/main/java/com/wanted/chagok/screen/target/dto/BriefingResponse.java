package com.wanted.chagok.screen.target.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * API 57 오늘 운영 브리핑 응답 (P1-보완 04, 사장 전용, 계약 chagok-docs#317 issuecomment-7344348004). 값만 담는다 — 판정은
 * {@code BriefingService}와 각 도메인 {@code api}가 한다. 연락처는 싣지 않는다(이름·차량번호만, 상세는 기존 화면).
 *
 * @param date                  오늘 (Asia/Seoul)
 * @param tasks                 업무 종류별 한 줄, 우선순위 순(0건도 싣는다)
 * @param distinctCustomerCount 도래·임박 미연락·연락 후 미예약·취소 후 미재예약 고객의 합집합 수(「오늘 확인할 고객 n명」)
 * @param slots                 내일부터 7일의 등록 예약 수(예약 공백, 「예약 가능」이 아님)
 */
public record BriefingResponse(LocalDate date, List<Task> tasks, int distinctCustomerCount, Slots slots) {

    /**
     * @param key         업무 종류(PAST_DUE_RESERVATION·DUE_NOT_CONTACTED·SOON_NOT_CONTACTED·CONTACTED_NO_RESERVATION·
     *                    CANCELED_NOT_REBOOKED·TODAY_RESERVATIONS)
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
     * @param date          그 업무의 기준 날짜(예약 날짜·다음 정비일·연락일·취소된 예약의 날짜)
     */
    public record TaskItem(Long reservationId, long customerId, String customerName, Long vehicleId, String plateNumber,
                           LocalDate date) {
    }

    /**
     * @param days   내일부터 7일의 날짜별 등록 예약 수(취소 제외)
     * @param lowest 그중 가장 적은 날짜들
     * @param hint   도래 미연락 차량이 있을 때만 「예약이 적은 날」 안내 문구, 없으면 null
     */
    public record Slots(List<Day> days, List<LocalDate> lowest, String hint) {
    }

    public record Day(LocalDate date, int count) {
    }
}
