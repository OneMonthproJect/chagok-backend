package com.wanted.chagok.domain.reservation.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 예약 소요 칸 계산(D-21 개정, 08 0.3·0.4·16 R33) — 범위·24:00·칸 시작·겹침 경계 */
class ReservationSlotsTest {

    private static final LocalDateTime TEN = LocalDateTime.of(2026, 12, 8, 10, 0);

    @Test
    @DisplayName("칸 수 1~4만, 끝 시각 = 시작 + 칸 × 30분, 24:00 정각에 끝나는 것은 허용·넘으면 아님")
    void rangeAndEnd() {
        assertThat(ReservationSlots.isValidCount(0)).isFalse();
        assertThat(ReservationSlots.isValidCount(1)).isTrue();
        assertThat(ReservationSlots.isValidCount(4)).isTrue();
        assertThat(ReservationSlots.isValidCount(5)).isFalse();
        assertThat(ReservationSlots.end(TEN, 3)).isEqualTo(TEN.plusMinutes(90));
        assertThat(ReservationSlots.endsWithinDay(TEN.withHour(22), 4)).isTrue();
        assertThat(ReservationSlots.endsWithinDay(TEN.withHour(23).withMinute(30), 2)).isFalse();
    }

    @Test
    @DisplayName("칸 시작 시각은 시작부터 30분씩")
    void starts() {
        assertThat(ReservationSlots.starts(TEN, 3)).containsExactly(TEN, TEN.plusMinutes(30), TEN.plusMinutes(60));
        assertThat(ReservationSlots.starts(TEN, 1)).containsExactly(TEN);
    }

    @Test
    @DisplayName("겹침은 반열린 구간 — 끝 = 시작은 겹치지 않음, 1칸끼리는 같은 시작 시각일 때만")
    void overlaps() {
        assertThat(ReservationSlots.overlaps(TEN, 3, TEN.plusMinutes(60), 1)).isTrue();
        assertThat(ReservationSlots.overlaps(TEN, 3, TEN.plusMinutes(90), 1)).isFalse();
        assertThat(ReservationSlots.overlaps(TEN.minusMinutes(90), 3, TEN, 1)).isFalse();
        assertThat(ReservationSlots.overlaps(TEN.minusMinutes(60), 3, TEN, 1)).isTrue();
        assertThat(ReservationSlots.overlaps(TEN, 1, TEN, 1)).isTrue();
        assertThat(ReservationSlots.overlaps(TEN, 1, TEN.plusMinutes(30), 1)).isFalse();
        assertThat(ReservationSlots.overlaps(TEN, 2, TEN.plusDays(1), 2)).isFalse();
    }
}
