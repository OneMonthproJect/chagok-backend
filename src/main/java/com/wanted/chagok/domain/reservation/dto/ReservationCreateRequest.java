package com.wanted.chagok.domain.reservation.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDateTime;
import java.util.List;

/**
 * API 16 예약 등록 요청 (08 16번). 요청에 {@code shopId}가 없다 — 정비소는 토큰에서 온다 (08 0.1). 본문에
 * {@code shopId}가 와도 읽지 않는다 (X8). P0-나머지부터 담당 정비사 {@code assigneeId}가 필수다(D-51, R19).
 *
 * <p>여기서는 형식(필수·길이)만 본다. 30분 단위·항목·담당·날짜 검증은 차량 소유 확인 뒤 service가 08 16번의 순서대로 한다.
 *
 * @param vehicleId  그 정비소 차량. 0·음수처럼 없는 번호도 형식 오류가 아니라 소유 확인에서 404다 (08 0.1)
 * @param reservedAt 분이 00·30, 초 00 (R1), 날짜 ≥ 오늘 (R2) — service
 * @param purpose    예약 목적. 없으면 항목 없음·기타 아님·메모 없음
 * @param assigneeId 담당 정비사. 그 정비소의 사장·정비사여야 한다(없음·남의 것은 400, R20·X13) — service
 * @param slotCount  (D-21 개정, 선택) 소요 30분 칸 수 1~4. null이면 1. 범위·24:00은 service(400 field slotCount, R33)
 * @param contactLogId (P2-E2 3단계, 선택) 이 예약을 정한 「예약함」 연락 기록. 같은 정비소·이 차량 고객·결과 RESERVED·아직 연결 안 됨이어야 한다(아니면 400 field contactLogId)
 */
public record ReservationCreateRequest(
        @NotNull(message = "필수 입력입니다.")
        Long vehicleId,
        @NotNull(message = "필수 입력입니다.")
        LocalDateTime reservedAt,
        @Valid
        Purpose purpose,
        @NotNull(message = "필수 입력입니다.")
        Long assigneeId,
        Long contactLogId,
        Integer slotCount) {

    /** 연락 연결 없이(기존 호출·시험) */
    public ReservationCreateRequest(Long vehicleId, LocalDateTime reservedAt, Purpose purpose, Long assigneeId) {
        this(vehicleId, reservedAt, purpose, assigneeId, null, null);
    }

    /** 소요 칸 없이(1칸, V9 전 호출·시험) */
    public ReservationCreateRequest(Long vehicleId, LocalDateTime reservedAt, Purpose purpose, Long assigneeId, Long contactLogId) {
        this(vehicleId, reservedAt, purpose, assigneeId, contactLogId, null);
    }

    /**
     * @param itemIds 그 정비소의 쓰는 항목, 중복 없음 (X11), 20개 이하(08 0.1 입력 상한, D-84). 없으면 빈 목록으로 본다
     * @param other   기본 false
     * @param memo    ~200자
     */
    public record Purpose(
            @Size(max = 20, message = "20개 이하로 넣어 주세요.")
            List<Long> itemIds,
            Boolean other,
            @Size(max = 200, message = "200자 이하로 입력해 주세요.")
            String memo) {
    }
}
