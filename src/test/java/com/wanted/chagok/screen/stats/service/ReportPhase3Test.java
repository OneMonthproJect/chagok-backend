package com.wanted.chagok.screen.stats.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.wanted.chagok.domain.reservation.api.ReservationStat;
import com.wanted.chagok.screen.stats.dto.ReportResponse;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** P2-E2 3단계 순수 규칙: 취소 사유 구성(#28)·R10 문턱(사유 5건·40%)·연락 → 예약 연결(#37·#38). */
class ReportPhase3Test {

    private static final LocalDateTime AT = LocalDateTime.parse("2026-12-01T10:00:00");

    private static ReservationStat r(long id, String status, String reason, Long contactLogId) {
        return new ReservationStat(id, id, AT, status, 1L, AT.minusDays(3), "CANCELED".equals(status) ? AT : null, reason, contactLogId);
    }

    private static List<ReservationStat> canceled(String... reasons) {
        List<ReservationStat> list = new ArrayList<>();
        long id = 1;
        for (String reason : reasons) {
            list.add(r(id++, "CANCELED", reason, null));
        }
        return list;
    }

    @Test
    @DisplayName("사유 구성: 취소만 세고 5개 키는 늘 있다(0 포함), 사유 없음은 notRecorded")
    void reasons() {
        List<ReservationStat> list = new ArrayList<>(canceled("CUSTOMER_SCHEDULE", null, "OTHER"));
        list.add(r(9, "COMPLETED", null, null));
        ReportResponse.CancelReasons reasons = ReportOutcomes.cancelReasons(list);
        assertThat(reasons.canceled()).isEqualTo(3);
        assertThat(reasons.recorded()).isEqualTo(2);
        assertThat(reasons.notRecorded()).isEqualTo(1);
        assertThat(reasons.byReason()).containsOnlyKeys("CUSTOMER_SCHEDULE", "DONE_ELSEWHERE", "NOT_NEEDED", "SHOP_SCHEDULE", "OTHER");
    }

    @Test
    @DisplayName("R10 경계: 사유 4건이면 없음, 5건 중 2건(40%)이면 R10(우선 4, 대안 2개), 5건 중 1건씩이면 없음, 미입력은 분모에 넣지 않는다")
    void r10() {
        assertThat(ReportOutcomes.r10(ReportOutcomes.cancelReasons(canceled("OTHER", "OTHER", "OTHER", "OTHER", null)))).isEmpty();
        var hit = ReportOutcomes.r10(ReportOutcomes.cancelReasons(canceled("DONE_ELSEWHERE", "DONE_ELSEWHERE", "OTHER", "NOT_NEEDED",
            "CUSTOMER_SCHEDULE", null, null)));
        assertThat(hit).hasValueSatisfying(s -> {
            assertThat(s.id()).isEqualTo("R10");
            assertThat(s.message()).contains("「다른 곳에서 정비」 사유가 40%로 가장 많습니다");
            assertThat(s.evidence()).containsEntry("recorded", 5L).containsKey("alternatives");
            assertThat(s.link()).isEqualTo("RESERVATIONS_TAB");
        });
        assertThat(ReportOutcomes.r10(ReportOutcomes.cancelReasons(canceled("DONE_ELSEWHERE", "OTHER", "NOT_NEEDED", "CUSTOMER_SCHEDULE",
            "SHOP_SCHEDULE")))).isEmpty();
    }

    @Test
    @DisplayName("연락 → 예약: 연결된 연락 수·비율, 방문 완료·대기, 분모 0이면 비율 null")
    void contactReservations() {
        ReportResponse.ContactReservations c = ReportOutcomes.contactReservations(4,
            List.of(r(1, "COMPLETED", null, 11L), r(2, "RESERVED", null, 12L), r(3, "CANCELED", null, 13L)));
        assertThat(c.reservedContacts()).isEqualTo(4);
        assertThat(c.linked()).isEqualTo(3);
        assertThat(c.linkedRate()).isEqualTo(0.75);
        assertThat(c.visited()).isEqualTo(1);
        assertThat(c.pending()).isEqualTo(1);
        assertThat(ReportOutcomes.contactReservations(0, List.of()).linkedRate()).isNull();
    }

    @Test
    @DisplayName("R10 동률: 같은 건수의 사유가 둘이면 「가장 많은 사유 중 하나」(단정하지 않음), 고르는 사유는 사유 순서")
    void r10Tie() {
        var hit = ReportOutcomes.r10(ReportOutcomes.cancelReasons(canceled("NOT_NEEDED", "NOT_NEEDED", "DONE_ELSEWHERE", "DONE_ELSEWHERE", "OTHER")));
        assertThat(hit).hasValueSatisfying(s -> {
            assertThat(s.message()).contains("「다른 곳에서 정비」 사유가 40%로 가장 많은 사유 중 하나입니다");
            assertThat(s.evidence()).containsEntry("reason", "DONE_ELSEWHERE");
        });
    }

    @Test
    @DisplayName("40 정정: 사유가 있는 취소를 노쇼·완료로 정정하면 사유를 비운다(DB CHECK: 취소일 때만), 정정으로 취소가 되면 「미입력」")
    void correctClearsReason() {
        var r = com.wanted.chagok.domain.reservation.entity.Reservation.register(1L, 2L, AT, false, null, 3L);
        org.springframework.test.util.ReflectionTestUtils.setField(r, "version", 0);
        r.cancel(0, AT, com.wanted.chagok.domain.reservation.entity.CancelReason.DONE_ELSEWHERE);
        assertThat(r.getCancelReason()).isEqualTo(com.wanted.chagok.domain.reservation.entity.CancelReason.DONE_ELSEWHERE);
        r.correctStatus(com.wanted.chagok.domain.reservation.entity.ReservationStatus.NO_SHOW, AT.plusHours(1));
        assertThat(r.getCancelReason()).isNull();
        r.correctStatus(com.wanted.chagok.domain.reservation.entity.ReservationStatus.CANCELED, AT.plusHours(2));
        assertThat(r.getCancelReason()).isNull();
    }
}
