package com.wanted.chagok.domain.reservation.api;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 예약 소요 칸 계산 한 곳 (D-21 개정 — PM 승인 chagok-docs#315 issuecomment-7467969729, 계약 chagok-docs#359, V9 {@code reservation.slot_count}).
 * 예약은 시작 시각({@code reserved_at})부터 30분 칸 {@code slotCount}개(1~4)를 차지한다. 등록·변경(16·19)의 칸 수 검증·담당 겹침·운영시간과
 * 운영시간 저장의 걸린 예약(70·71, screen)이 모두 이 계산을 쓴다. 값만 다루는 순수 함수다.
 */
public final class ReservationSlots {

    /** 한 칸 길이(분) — D-21 30분 단위 */
    public static final int SLOT_MINUTES = 30;
    /** 칸 수 기본값(요청에서 뺐을 때, V9 전 행) */
    public static final int DEFAULT_COUNT = 1;
    /** 칸 수 상한 — 4칸 = 2시간 (PM 승인, V9 CHECK {@code ck_reservation_slot_count}와 같음) */
    public static final int MAX_COUNT = 4;

    private ReservationSlots() {
    }

    /** 칸 수가 허용 범위(1~상한)인지 */
    public static boolean isValidCount(int slotCount) {
        return slotCount >= DEFAULT_COUNT && slotCount <= MAX_COUNT;
    }

    /** 끝 시각 = 시작 + 칸 수 × 30분 */
    public static LocalDateTime end(LocalDateTime start, int slotCount) {
        return start.plusMinutes((long) slotCount * SLOT_MINUTES);
    }

    /** 끝 시각이 그날 24:00을 넘지 않는지(24:00 정각에 끝나는 것은 허용) */
    public static boolean endsWithinDay(LocalDateTime start, int slotCount) {
        return !end(start, slotCount).isAfter(start.toLocalDate().plusDays(1).atStartOfDay());
    }

    /** 차지하는 칸의 시작 시각들 [시작, +30분, …] — 운영시간은 칸마다 이 시각으로 판정한다(08 0.4) */
    public static List<LocalDateTime> starts(LocalDateTime start, int slotCount) {
        List<LocalDateTime> starts = new ArrayList<>(slotCount);
        for (int i = 0; i < slotCount; i++) {
            starts.add(start.plusMinutes((long) i * SLOT_MINUTES));
        }
        return starts;
    }

    /** 두 예약의 시간이 겹치는지 — 반열린 구간 [시작, 끝), 한쪽 끝 = 다른 쪽 시작은 겹치지 않음(08 0.3 MECHANIC_SLOT_CONFLICT) */
    public static boolean overlaps(LocalDateTime aStart, int aCount, LocalDateTime bStart, int bCount) {
        return aStart.isBefore(end(bStart, bCount)) && bStart.isBefore(end(aStart, aCount));
    }
}
