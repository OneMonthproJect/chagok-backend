package com.wanted.chagok.screen.stats.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.wanted.chagok.domain.contact.api.ContactRef;
import com.wanted.chagok.domain.reservation.api.ReservationStat;
import com.wanted.chagok.screen.stats.dto.ReportResponse;
import com.wanted.chagok.screen.stats.dto.ReportResponse.Recovery;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * P2-E2 2단계 취소·노쇼·회복 지표와 규칙 (계약 chagok-docs#335 issuecomment-7373056467, 확정값 7372422712). 오늘 = 2026-11-30.
 * 관찰 기간 N일 = 사건 날짜 다음 날 ~ N일째, N일째가 오늘보다 앞이면 관찰 끝.
 */
class ReportOutcomesTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 30);

    private static ReservationStat r(long id, long vehicle, String at, String status, long assignee, String created) {
        return new ReservationStat(id, vehicle, LocalDateTime.parse(at), status, assignee, LocalDateTime.parse(created), null);
    }

    private static ContactRef c(long customer, String result, String at) {
        return new ContactRef(customer, result, LocalDateTime.parse(at));
    }

    @Test
    @DisplayName("관찰 기간: N일째 포함·다음 날 제외, 사건 당일은 회복 아님, N일째가 오늘이면 아직 관찰 중")
    void observationWindow() {
        LocalDate e = LocalDate.of(2026, 11, 20);
        assertThat(ReportOutcomes.within(e, LocalDate.of(2026, 11, 27), 7)).isTrue();
        assertThat(ReportOutcomes.within(e, LocalDate.of(2026, 11, 28), 7)).isFalse();
        assertThat(ReportOutcomes.within(e, e, 7)).isFalse();
        assertThat(ReportOutcomes.observed(LocalDate.of(2026, 11, 22), 7, TODAY)).isTrue();   // 7일째 11-29 < 오늘
        assertThat(ReportOutcomes.observed(LocalDate.of(2026, 11, 23), 7, TODAY)).isFalse();  // 7일째가 오늘 → 관찰 중
    }

    @Test
    @DisplayName("회복: 관찰 끝난 것만 분모, 관찰 중은 pending(미회복으로 보지 않음), 분모 0이면 비율 null")
    void recoveryCountsOnlyObserved() {
        List<LocalDate> events = List.of(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 2), LocalDate.of(2026, 11, 28));
        Recovery rec = ReportOutcomes.recovery(events, d -> d, 7, TODAY, d -> d.getDayOfMonth() == 1);
        assertThat(rec).isEqualTo(new Recovery(2, 1, 0.5, 1));
        assertThat(ReportOutcomes.recovery(List.of(LocalDate.of(2026, 11, 29)), d -> d, 7, TODAY, d -> true))
            .isEqualTo(new Recovery(0, 0, null, 1));
    }

    @Test
    @DisplayName("#25 칸별 결과: 취소·노쇼 포함 전체, 취소·노쇼는 따로, 요일·시 순")
    void outcomeCells() {
        List<ReportResponse.OutcomeCell> cells = ReportOutcomes.outcomeCells(List.of(
            r(1, 1, "2026-11-23T10:00", "COMPLETED", 7, "2026-11-01T09:00"),
            r(2, 2, "2026-11-23T10:30", "CANCELED", 7, "2026-11-01T09:00"),
            r(3, 3, "2026-11-23T10:00", "NO_SHOW", 7, "2026-11-01T09:00"),
            r(4, 4, "2026-11-24T09:00", "RESERVED", 7, "2026-11-01T09:00")));
        assertThat(cells).containsExactly(new ReportResponse.OutcomeCell("MONDAY", 10, 3, 1, 1), new ReportResponse.OutcomeCell("TUESDAY", 9, 1, 0, 0));
    }

    @Test
    @DisplayName("#29·#33 반복: 같은 차량 2회부터, 1회는 아님 / #32 첫 방문 예정: 예약 날짜 전 방문 없음 / #36 같은 시각·담당 방문 완료")
    void repeatFirstVisitSlot() {
        List<ReservationStat> year = List.of(r(1, 1, "2026-03-01T10:00", "NO_SHOW", 7, "2026-02-01T09:00"),
            r(2, 1, "2026-06-01T10:00", "NO_SHOW", 7, "2026-05-01T09:00"), r(3, 2, "2026-06-01T10:00", "NO_SHOW", 7, "2026-05-01T09:00"));
        assertThat(ReportOutcomes.repeatVehicles(year, ReservationStat::noShow)).containsExactly(1L);

        ReservationStat n1 = r(10, 1, "2026-11-20T10:00", "NO_SHOW", 7, "2026-11-01T09:00");
        ReservationStat n2 = r(11, 2, "2026-11-21T10:00", "NO_SHOW", 8, "2026-11-01T09:00");
        Map<Long, List<LocalDate>> visits = Map.of(1L, List.of(LocalDate.of(2026, 10, 1)), 2L, List.of(LocalDate.of(2026, 11, 21)));
        assertThat(ReportOutcomes.firstVisitPlanned(List.of(n1, n2), visits)).isEqualTo(1); // n2는 같은 날 방문만 → 그 전 방문 없음

        ReservationStat done = r(12, 9, "2026-11-20T10:00", "COMPLETED", 7, "2026-11-19T09:00");
        ReservationStat otherStaff = r(13, 9, "2026-11-21T10:00", "COMPLETED", 9, "2026-11-19T09:00");
        assertThat(ReportOutcomes.slotReused(List.of(n1, n2), List.of(n1, n2, done, otherStaff))).isEqualTo(1);
    }

    @Test
    @DisplayName("#35 재예약: 노쇼 뒤 등록(등록 시각 > 노쇼 시각)한 취소·노쇼 아닌 예약, 14일째 포함·15일째 제외, 미리 잡아 둔 예약은 아님")
    void rebookedWithin14() {
        ReservationStat n = r(1, 1, "2026-11-01T10:00", "NO_SHOW", 7, "2026-10-20T09:00");
        assertThat(ReportOutcomes.rebookedWithin(n, n.reservedAt(), List.of(r(2, 1, "2026-12-01T10:00", "RESERVED", 7, "2026-11-15T09:00")), 14))
            .isTrue();
        assertThat(ReportOutcomes.rebookedWithin(n, n.reservedAt(), List.of(r(2, 1, "2026-12-01T10:00", "RESERVED", 7, "2026-11-16T09:00")), 14))
            .isFalse();
        assertThat(ReportOutcomes.rebookedWithin(n, n.reservedAt(), List.of(r(2, 1, "2026-12-01T10:00", "RESERVED", 7, "2026-10-25T09:00")), 14))
            .isFalse(); // 노쇼 전에 잡아 둔 예약
        assertThat(ReportOutcomes.rebookedWithin(n, n.reservedAt(), List.of(r(2, 1, "2026-12-01T10:00", "CANCELED", 7, "2026-11-05T09:00")), 14))
            .isFalse();
    }

    @Test
    @DisplayName("#39 부재 후 재연락: 7일 안 같은 고객 다음 연락, 관찰 중은 pending")
    void absentFollowUp() {
        List<ContactRef> period = List.of(c(1, "ABSENT", "2026-11-10T10:00"), c(2, "ABSENT", "2026-11-10T11:00"),
            c(3, "ABSENT", "2026-11-27T10:00"), c(4, "CONTACTED", "2026-11-10T10:00"));
        List<ContactRef> all = List.of(period.get(0), period.get(1), period.get(2), period.get(3), c(1, "RESERVED", "2026-11-17T10:00"),
            c(2, "RESERVED", "2026-11-18T10:00"));
        assertThat(ReportOutcomes.absentFollowUp(period, all, TODAY)).isEqualTo(new Recovery(2, 1, 0.5, 1));
    }

    @Test
    @DisplayName("R6 재료: 노쇼+14일이 지났고 그 뒤 재예약·방문·연락이 모두 없는 차량만, 연락 거부·번호 오류 고객 제외, 차량마다 최근 노쇼")
    void notRecovered() {
        ReservationStat a = r(1, 1, "2026-11-01T10:00", "NO_SHOW", 7, "2026-10-20T09:00"); // 대상
        ReservationStat b = r(2, 2, "2026-11-01T10:00", "NO_SHOW", 7, "2026-10-20T09:00"); // 그 뒤 연락 있음
        ReservationStat refused = r(3, 3, "2026-11-01T10:00", "NO_SHOW", 7, "2026-10-20T09:00");
        ReservationStat recent = r(4, 4, "2026-11-20T10:00", "NO_SHOW", 7, "2026-11-10T09:00"); // 14일 안 지남
        Map<Long, Long> vc = Map.of(1L, 11L, 2L, 12L, 3L, 13L, 4L, 14L);
        Map<Long, List<ContactRef>> contacts = Map.of(12L, List.of(c(12, "CONTACTED", "2026-11-03T10:00")));
        Set<Long> excluded = ReportOutcomes.notContactable(List.of(c(13, "CONTACTED", "2026-10-01T10:00"), c(13, "REFUSED", "2026-10-05T10:00")));
        assertThat(excluded).containsExactly(13L);

        List<ReservationStat> result = ReportOutcomes.notRecovered(List.of(a, b, refused, recent), Map.of(), Map.of(), vc, contacts, excluded, TODAY);
        assertThat(result).extracting(ReservationStat::vehicleId).containsExactly(1L);
    }

    @Test
    @DisplayName("R8: 칸 취소+노쇼 3건·칸 5건·전체 비율 2배 정확히면 제안, 칸 4건이면 없음 — 원인은 단정하지 않는다")
    void r8Thresholds() {
        // 전체 20건 중 취소·노쇼 6 → 30%. 칸 월 10시 5건 중 3 → 60% = 정확히 2배
        List<ReportResponse.OutcomeCell> cells = List.of(new ReportResponse.OutcomeCell("MONDAY", 10, 5, 2, 1),
            new ReportResponse.OutcomeCell("TUESDAY", 9, 15, 3, 0));
        ReportResponse.Suggestion s = ReportOutcomes.r8(cells).orElseThrow();
        assertThat(s.id()).isEqualTo("R8");
        assertThat(s.message()).isEqualTo("월요일 10시 예약의 취소·노쇼가 60%로 전체(30%)보다 높습니다. 원인은 기록만으로 알 수 없습니다.");
        assertThat(s.link()).isEqualTo("RESERVATIONS_TAB");
        assertThat(s.evidence().get("alternatives")).isEqualTo(List.of("그 시간대 예약 전 확인 연락", "운영시간 조정 검토"));
        assertThat(ReportOutcomes.r8(List.of(new ReportResponse.OutcomeCell("MONDAY", 10, 4, 2, 1),
            new ReportResponse.OutcomeCell("TUESDAY", 9, 16, 3, 0)))).isEmpty(); // 칸 4건
    }

    @Test
    @DisplayName("R9: 직전 취소 비중 +10%p 정확히면 제안, 한쪽 기간 4건이면 없음")
    void r9Thresholds() {
        Map<String, Long> cur = Map.of("SAME_DAY", 2L, "D1_2", 1L, "D3_7", 2L, "D8_PLUS", 0L);   // 3/5 = 60%
        Map<String, Long> prev = Map.of("SAME_DAY", 1L, "D1_2", 1L, "D3_7", 3L, "D8_PLUS", 0L);  // 2/5 = 40%
        assertThat(ReportOutcomes.r9(5, cur, 5, prev)).isPresent();
        Map<String, Long> prev50 = Map.of("SAME_DAY", 5L, "D1_2", 0L, "D3_7", 5L, "D8_PLUS", 0L); // 50% → +10%p
        assertThat(ReportOutcomes.r9(5, cur, 10, prev50)).isPresent();
        Map<String, Long> prev55 = Map.of("SAME_DAY", 11L, "D1_2", 0L, "D3_7", 9L, "D8_PLUS", 0L); // 55% → +5%p
        assertThat(ReportOutcomes.r9(5, cur, 20, prev55)).isEmpty();
        assertThat(ReportOutcomes.r9(5, cur, 4, prev)).isEmpty();
    }

    @Test
    @DisplayName("R13: 앞으로 7일 예약 5건 이상·한 담당 60% 정확히면 제안(평가 아님), 4건이면 없음 / R7: 반복 노쇼 차량의 앞으로 예약")
    void r13AndR7() {
        List<ReservationStat> five = List.of(r(1, 1, "2026-12-01T10:00", "RESERVED", 7, "2026-11-20T09:00"),
            r(2, 2, "2026-12-01T11:00", "RESERVED", 7, "2026-11-20T09:00"), r(3, 3, "2026-12-02T10:00", "RESERVED", 7, "2026-11-20T09:00"),
            r(4, 4, "2026-12-02T11:00", "RESERVED", 8, "2026-11-20T09:00"), r(5, 5, "2026-12-03T10:00", "RESERVED", 8, "2026-11-20T09:00"),
            r(6, 6, "2026-12-03T11:00", "CANCELED", 8, "2026-11-20T09:00"));
        ReportResponse.Suggestion s = ReportOutcomes.r13(five, Map.of(7L, "김정비")).orElseThrow();
        assertThat(s.message()).isEqualTo("앞으로 7일 예약의 60%가 김정비에게 배정돼 있습니다. 업무 평가가 아니라 일정 조정 참고입니다.");
        assertThat(ReportOutcomes.r13(five.subList(0, 4), Map.of())).isEmpty();

        assertThat(ReportOutcomes.r7(five, Set.of(2L, 6L)).orElseThrow().evidence().get("vehicles")).isEqualTo(1L); // 6은 취소 예약
        assertThat(ReportOutcomes.r7(five, Set.of(99L))).isEmpty();
    }

    @Test
    @DisplayName("제안 순서: 우선순위 1(R2·R3·R6) → 2(R7) → 3(R8·R9·R13)")
    void ordered() {
        List<ReportResponse.Suggestion> in = List.of(new ReportResponse.Suggestion("R13", "", Map.of(), ""),
            new ReportResponse.Suggestion("R7", "", Map.of(), ""), new ReportResponse.Suggestion("R6", "", Map.of(), ""),
            new ReportResponse.Suggestion("R2", "", Map.of(), ""), new ReportResponse.Suggestion("R8", "", Map.of(), ""));
        assertThat(ReportOutcomes.ordered(in)).extracting(ReportResponse.Suggestion::id).containsExactly("R2", "R6", "R7", "R8", "R13");
    }
}
