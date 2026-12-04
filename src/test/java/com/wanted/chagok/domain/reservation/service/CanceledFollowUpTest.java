package com.wanted.chagok.domain.reservation.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.wanted.chagok.domain.reservation.api.ReservationStat;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 「취소 후 미재예약」 판정 (P1-보완 04, 57·58 공통). 기준: 가장 나중에 등록한 취소 예약의 등록 시각 이후 등록된 취소·노쇼 아닌 예약(PM #315 ②). */
class CanceledFollowUpTest {

    private static ReservationStat r(long id, long vehicle, String at, String status) {
        return new ReservationStat(id, vehicle, LocalDateTime.parse(at), status, 1, LocalDateTime.parse(at).minusDays(3));
    }

    @Test
    @DisplayName("취소 뒤 같은 차량에 취소 아닌 예약도 방문도 없으면 미재예약, 있으면 아님(예약 시각 같아도 재예약으로 본다)")
    void rebookedOrVisitedIsExcluded() {
        ReservationStat c1 = r(1, 10, "2026-11-10T10:00", "CANCELED");
        ReservationStat c2 = r(2, 20, "2026-11-12T10:00", "CANCELED");
        ReservationStat c3 = r(3, 30, "2026-11-14T10:00", "CANCELED");
        ReservationStat c4 = r(4, 40, "2026-11-15T10:00", "CANCELED");
        List<ReservationStat> all = List.of(c1, c2, c3, c4,
            r(5, 20, "2026-11-12T10:00", "RESERVED"),   // 같은 시각 다시 예약 → 재예약
            r(6, 30, "2026-11-01T10:00", "COMPLETED"),  // 취소 전 예약은 재예약이 아니다
            r(7, 40, "2026-11-20T10:00", "CANCELED"));  // 그 뒤 예약도 취소 → 재예약 아님(가장 늦은 취소가 기준)
        Map<Long, List<LocalDate>> visits = Map.of(30L, List.of(LocalDate.parse("2026-11-13")),  // 취소 전날 방문 → 재방문 아님
            10L, List.of(LocalDate.parse("2026-11-10")));                                           // 취소 예약 날 방문 → 확인됨

        Map<Long, ReservationStat> result = CanceledFollowUp.notRebooked(List.of(c1, c2, c3, c4, all.get(6)), all, visits);

        assertThat(result.keySet()).containsExactly(40L, 30L); // 기준 시각이 늦은 순
        assertThat(result.get(40L).reservationId()).isEqualTo(7);
    }

    private static ReservationStat r(long id, long vehicle, String at, String status, String createdAt) {
        return new ReservationStat(id, vehicle, LocalDateTime.parse(at), status, 1, LocalDateTime.parse(createdAt));
    }

    @Test
    @DisplayName("D2 재현(PM #315 ②): 23:00 예약을 취소하고 그 뒤 22:00(더 이른 시각)으로 다시 잡으면 재예약 — 등록 시각 기준")
    void rebookedAtEarlierTimeIsRebooked() {
        ReservationStat canceledA = r(1, 10, "2026-12-03T23:00", "CANCELED", "2026-12-03T09:00");
        ReservationStat rebookedB = r(2, 10, "2026-12-03T22:00", "RESERVED", "2026-12-03T09:30");

        assertThat(CanceledFollowUp.notRebooked(List.of(canceledA), List.of(canceledA, rebookedB), Map.of())).isEmpty();
    }

    @Test
    @DisplayName("등록 시각이 취소 예약과 같은 예약도 재예약(「이후」는 같은 시각 포함), 1분 앞서 등록된 것은 아님")
    void sameRegisteredTimeIsRebooked() {
        ReservationStat canceled = r(1, 10, "2026-12-03T23:00", "CANCELED", "2026-12-03T09:00");
        ReservationStat same = r(2, 10, "2026-12-04T10:00", "RESERVED", "2026-12-03T09:00");
        ReservationStat canceled2 = r(3, 20, "2026-12-03T23:00", "CANCELED", "2026-12-03T09:00");
        ReservationStat oneMinuteBefore = r(4, 20, "2026-12-04T10:00", "RESERVED", "2026-12-03T08:59");

        Map<Long, ReservationStat> result = CanceledFollowUp.notRebooked(List.of(canceled, canceled2),
            List.of(canceled, same, canceled2, oneMinuteBefore), Map.of());

        assertThat(result.keySet()).containsExactly(20L);
    }

    @Test
    @DisplayName("노쇼 예약은 재예약으로 치지 않고, 취소 예약보다 먼저 등록된 예약도 재예약이 아니다")
    void noShowAndEarlierRegisteredAreNotRebooked() {
        ReservationStat canceled1 = r(1, 10, "2026-11-20T10:00", "CANCELED", "2026-11-15T09:00");
        ReservationStat noShow = r(2, 10, "2026-11-22T10:00", "NO_SHOW", "2026-11-16T09:00");      // 취소 뒤 등록했지만 노쇼
        ReservationStat canceled2 = r(3, 20, "2026-11-18T10:00", "CANCELED", "2026-11-12T09:00");
        ReservationStat earlier = r(4, 20, "2026-11-25T10:00", "COMPLETED", "2026-11-10T09:00");   // 예약 시각은 뒤지만 취소 예약보다 먼저 등록

        Map<Long, ReservationStat> result = CanceledFollowUp.notRebooked(List.of(canceled1, canceled2),
            List.of(canceled1, noShow, canceled2, earlier), Map.of());

        assertThat(result.keySet()).containsExactly(10L, 20L);
    }

    @Test
    @DisplayName("한 차량에 취소가 여럿이면 가장 나중에 등록한 취소가 기준 — 그보다 먼저 등록된 다른 예약은 재예약이 아니다")
    void latestRegisteredCancelIsBase() {
        ReservationStat firstCancel = r(1, 10, "2026-11-25T10:00", "CANCELED", "2026-11-10T09:00");
        ReservationStat completed = r(2, 10, "2026-11-12T10:00", "COMPLETED", "2026-11-11T09:00");
        ReservationStat lastCancel = r(3, 10, "2026-11-20T10:00", "CANCELED", "2026-11-13T09:00");

        Map<Long, ReservationStat> result = CanceledFollowUp.notRebooked(List.of(firstCancel, lastCancel),
            List.of(firstCancel, completed, lastCancel), Map.of());

        assertThat(result.get(10L).reservationId()).isEqualTo(3);
    }

    @Test
    @DisplayName("취소가 아닌 예약을 넘겨도 무시하고, 취소가 없으면 빈 결과")
    void ignoresNonCanceled() {
        ReservationStat live = r(1, 10, "2026-11-10T10:00", "RESERVED");
        assertThat(CanceledFollowUp.notRebooked(List.of(live), List.of(live), Map.of())).isEmpty();
    }

    @Test
    @DisplayName("P2-E2 노쇼 후 미예약: 같은 판정을 노쇼 기준으로 — 가장 나중에 등록한 노쇼가 기준, 그 뒤 등록된 취소·노쇼 아닌 예약·노쇼 날짜 이후 방문이면 빠지고 "
        + "취소된 재예약은 예약으로 치지 않으며, 취소 예약은 기준이 아니다")
    void noShowBaseUsesSameRule() {
        ReservationStat ns1 = r(1, 10, "2026-11-20T10:00", "NO_SHOW", "2026-11-15T09:00");
        ReservationStat ns1Later = r(2, 10, "2026-11-22T10:00", "NO_SHOW", "2026-11-16T09:00");     // 같은 차량 두 번 → 하나, 나중 것이 기준
        ReservationStat ns2 = r(3, 20, "2026-11-18T10:00", "NO_SHOW", "2026-11-12T09:00");
        ReservationStat rebooked = r(4, 20, "2026-11-25T10:00", "RESERVED", "2026-11-18T12:00");    // 노쇼 뒤 예약 → 빠짐
        ReservationStat ns3 = r(5, 30, "2026-11-19T10:00", "NO_SHOW", "2026-11-12T09:00");
        ReservationStat canceledRebook = r(6, 30, "2026-11-26T10:00", "CANCELED", "2026-11-20T09:00"); // 취소된 재예약 → 예약 아님
        ReservationStat ns4 = r(7, 40, "2026-11-17T10:00", "NO_SHOW", "2026-11-12T09:00");
        ReservationStat canceledOnly = r(8, 50, "2026-11-21T10:00", "CANCELED", "2026-11-12T09:00");  // 취소는 노쇼 기준이 아님
        List<ReservationStat> all = List.of(ns1, ns1Later, ns2, rebooked, ns3, canceledRebook, ns4, canceledOnly);
        Map<Long, List<LocalDate>> visits = Map.of(40L, List.of(LocalDate.parse("2026-11-17")));     // 노쇼 날 방문 → 확인됨

        Map<Long, ReservationStat> result = CanceledFollowUp.notRebooked(ReservationStat::noShow, all, all, visits);

        assertThat(result.keySet()).containsExactly(10L, 30L); // 기준 노쇼 예약 시각이 늦은 순
        assertThat(result.get(10L).reservationId()).isEqualTo(2);
    }
}
