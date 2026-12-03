package com.wanted.chagok.domain.reservation.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.wanted.chagok.domain.reservation.api.CancellationSummary;
import com.wanted.chagok.domain.reservation.api.ReservationStat;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 취소 시각(㉑ canceled_at) 기준 취소 집계 (58 cancellations, 계약 chagok-docs#317 issuecomment-7371208653). */
class CancellationStatsTest {

    private static final LocalDateTime CANCELED_AT = LocalDateTime.parse("2026-11-01T15:00");

    /** 취소 예약: 예약 시각, 취소 시각(null이면 기록 없음) */
    private static ReservationStat canceled(long id, long vehicle, String reservedAt, LocalDateTime canceledAt) {
        return new ReservationStat(id, vehicle, LocalDateTime.parse(reservedAt), "CANCELED", 1,
            LocalDateTime.parse("2026-10-20T09:00"), canceledAt);
    }

    /** 다른 예약: 상태, 등록 시각 */
    private static ReservationStat booking(long id, long vehicle, String status, String createdAt) {
        return new ReservationStat(id, vehicle, LocalDateTime.parse("2026-12-01T10:00"), status, 1, LocalDateTime.parse(createdAt));
    }

    private static CancellationSummary summarize(List<ReservationStat> canceled, List<ReservationStat> vehicleReservations) {
        return CancellationStats.summarize(canceled, vehicleReservations);
    }

    @Test
    @DisplayName("취소 시각이 없는 취소는 withoutTime으로만 세고 두 지표에서 뺀다, 취소가 아닌 줄은 무시")
    void withoutTimeIsExcluded() {
        ReservationStat noTime = canceled(1, 10, "2026-11-05T10:00", null);
        ReservationStat withTime = canceled(2, 20, "2026-11-05T10:00", CANCELED_AT);
        ReservationStat notCanceled = booking(3, 30, "RESERVED", "2026-11-02T10:00");

        CancellationSummary s = summarize(List.of(noTime, withTime, notCanceled),
            List.of(booking(4, 10, "RESERVED", "2026-11-02T10:00"))); // 시각 없는 취소의 차량은 재예약이 있어도 세지 않는다

        assertThat(s.withoutTime()).isEqualTo(1);
        assertThat(s.withTime()).isEqualTo(1);
        assertThat(s.rebookedWithin14Days()).isZero();
        assertThat(s.leadTime().values().stream().mapToLong(Long::longValue).sum()).isEqualTo(1);
    }

    @ParameterizedTest(name = "등록 {0} → 재예약 {1}")
    @CsvSource({
        "2026-11-01T15:00, true",   // 취소 시각과 같은 시각 등록 → 포함
        "2026-11-15T23:59, true",   // 취소 날짜 + 14일의 끝 → 포함
        "2026-11-16T00:00, false",  // 15일째 → 제외
        "2026-11-01T14:59, false",  // 취소 전에 이미 잡아 둔 예약은 재예약이 아니다
    })
    @DisplayName("14일 안 재예약: 등록 시각 ≥ 취소 시각, 등록 날짜 ≤ 취소 날짜 + 14일")
    void rebookWindow(String createdAt, boolean rebooked) {
        CancellationSummary s = summarize(List.of(canceled(1, 10, "2026-11-05T10:00", CANCELED_AT)),
            List.of(booking(2, 10, "RESERVED", createdAt)));

        assertThat(s.rebookedWithin14Days()).isEqualTo(rebooked ? 1 : 0);
    }

    @Test
    @DisplayName("노쇼·취소 예약과 다른 차량 예약은 재예약이 아니다")
    void onlyLiveSameVehicleCounts() {
        CancellationSummary s = summarize(List.of(canceled(1, 10, "2026-11-05T10:00", CANCELED_AT)),
            List.of(booking(2, 10, "NO_SHOW", "2026-11-03T10:00"),
                booking(3, 10, "CANCELED", "2026-11-03T10:00"),
                booking(4, 99, "RESERVED", "2026-11-03T10:00")));

        assertThat(s.rebookedWithin14Days()).isZero();
    }

    @ParameterizedTest(name = "예약 {0} → {1}")
    @CsvSource({
        "2026-10-31T10:00, SAME_DAY",  // 예약 시각이 지난 뒤 취소(음수)
        "2026-11-01T18:00, SAME_DAY",  // 당일
        "2026-11-02T09:00, D1_2",
        "2026-11-03T09:00, D1_2",
        "2026-11-04T09:00, D3_7",
        "2026-11-08T09:00, D3_7",
        "2026-11-09T09:00, D8_PLUS",
    })
    @DisplayName("취소 시점: 예약 날짜 − 취소 날짜 — 0 이하 / 1~2 / 3~7 / 8 이상, 키 네 개는 늘 있다")
    void leadTimeBuckets(String reservedAt, String key) {
        CancellationSummary s = summarize(List.of(canceled(1, 10, reservedAt, CANCELED_AT)), List.of());

        assertThat(s.leadTime()).containsOnlyKeys("SAME_DAY", "D1_2", "D3_7", "D8_PLUS");
        assertThat(s.leadTime().get(key)).isEqualTo(1);
    }
}
