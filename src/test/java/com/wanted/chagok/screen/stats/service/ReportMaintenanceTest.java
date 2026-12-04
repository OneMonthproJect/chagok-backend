package com.wanted.chagok.screen.stats.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.wanted.chagok.domain.customer.api.VehicleRef;
import com.wanted.chagok.domain.customer.api.VehicleSummary;
import com.wanted.chagok.domain.maintenance.api.MaintenanceRecordRef;
import com.wanted.chagok.domain.maintenance.api.RecordCount;
import com.wanted.chagok.domain.reservation.api.ReservationStat;
import com.wanted.chagok.screen.stats.dto.ReportResponse;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * P2-E3 정비·담당·차량 분석 (계약 chagok-docs#335 issuecomment-7381693062). 오늘 = 2026-11-30, 기간 11-01~11-30.
 * 사례일 뿐 공식 주기·고장률·업무 평가가 아니다 — 문장도 그렇게 밝히는지 본다.
 */
class ReportMaintenanceTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 30);
    private static final LocalDate START = LocalDate.of(2026, 11, 1);
    private static long seq = 1;

    private static MaintenanceRecordRef rec(long vehicle, long item, String date, String type, Integer mileage) {
        LocalDate d = LocalDate.parse(date);
        return new MaintenanceRecordRef(seq++, vehicle, item, d, mileage, type, "REPLACE".equals(type), d.atTime(10, 0), null, null);
    }

    private static VehicleRef ref(long id, String model, Integer year) {
        return new VehicleRef(id, id * 10, "P" + id, model, year, null);
    }

    @Test
    @DisplayName("#40 구분 4개 모두(0 포함) — 기록 수이고 방문 수가 아니다")
    void byType() {
        Map<String, Long> m = ReportMaintenance.byType(List.of(new RecordCount(1, "REPLACE", 3), new RecordCount(2, "REPLACE", 2)));
        assertThat(m).containsExactly(Map.entry("REPLACE", 5L), Map.entry("INSPECT", 0L), Map.entry("EXTERNAL", 0L), Map.entry("DECLINE", 0L));
    }

    @Test
    @DisplayName("#41 반복 교체: 직전 교체가 180일 정확히 앞이면 포함, 181일이면 제외, 같은 날 두 번은 반복 아님, 기간 밖 교체는 세지 않음")
    void repeats() {
        List<MaintenanceRecordRef> all = List.of(
            rec(1, 1, "2026-05-15", "REPLACE", null), rec(1, 1, "2026-11-11", "REPLACE", null),   // 180일 → 포함
            rec(2, 1, "2026-05-14", "REPLACE", null), rec(2, 1, "2026-11-11", "REPLACE", null),   // 181일 → 제외
            rec(3, 1, "2026-11-05", "REPLACE", null), rec(3, 1, "2026-11-05", "REPLACE", null),   // 같은 날
            rec(4, 1, "2026-10-01", "REPLACE", null), rec(4, 1, "2026-10-20", "REPLACE", null),   // 기간 밖
            rec(5, 2, "2026-11-02", "REPLACE", null), rec(5, 3, "2026-11-03", "REPLACE", null));  // 다른 항목
        List<ReportMaintenance.Repeat> r = ReportMaintenance.repeats(all, START, TODAY);
        assertThat(r).extracting(x -> x.record().vehicleId()).containsExactly(1L);
        assertThat(r.get(0).previousDate()).isEqualTo(LocalDate.of(2026, 5, 15));
    }

    @Test
    @DisplayName("#42 거절 후 교체: 90일째 포함·91일째 제외, 관찰 중(거절+90일이 오늘 이후)은 pending, 다른 항목 교체는 아님")
    void declineFollowUp() {
        LocalDate start = LocalDate.of(2026, 6, 1);
        List<MaintenanceRecordRef> all = List.of(
            rec(1, 1, "2026-06-01", "DECLINE", null), rec(1, 1, "2026-08-30", "REPLACE", null),   // 90일째 → 회복
            rec(2, 1, "2026-06-01", "DECLINE", null), rec(2, 1, "2026-08-31", "REPLACE", null),   // 91일째 → 아님
            rec(3, 1, "2026-06-02", "DECLINE", null), rec(3, 2, "2026-06-10", "REPLACE", null),   // 다른 항목
            rec(4, 1, "2026-11-20", "DECLINE", null));                                           // 관찰 중
        assertThat(ReportMaintenance.declineFollowUp(all, start, TODAY, TODAY)).isEqualTo(new ReportResponse.Recovery(3, 1, 0.3333, 1));
    }

    @Test
    @DisplayName("#43 담당 부하: 취소 제외, 상태별·가장 많은 날(같으면 이른 날)·요일 7개, 많은 순")
    void assigneeLoads() {
        List<ReservationStat> rs = List.of(
            stat(1, "2026-11-23T10:00", "COMPLETED", 7), stat(2, "2026-11-23T11:00", "RESERVED", 7), stat(3, "2026-11-24T10:00", "NO_SHOW", 7),
            stat(4, "2026-11-24T11:00", "CANCELED", 7), stat(5, "2026-11-25T10:00", "IN_PROGRESS", 8));
        List<ReportResponse.AssigneeLoad> loads = ReportMaintenance.assigneeLoads(rs, Map.of(7L, "김정비"));
        assertThat(loads).extracting(ReportResponse.AssigneeLoad::staffId).containsExactly(7L, 8L);
        ReportResponse.AssigneeLoad a = loads.get(0);
        assertThat(List.of(a.reserved(), a.inProgress(), a.completed(), a.noShow())).containsExactly(1L, 0L, 1L, 1L);
        assertThat(a.peakDate()).isEqualTo(LocalDate.of(2026, 11, 23));
        assertThat(a.peakCount()).isEqualTo(2);
        assertThat(a.byWeekday()).hasSize(7).containsEntry("MONDAY", 2L).containsEntry("TUESDAY", 1L);
        assertThat(loads.get(1).name()).isEmpty();
    }

    private static ReservationStat stat(long id, String at, String status, long assignee) {
        return new ReservationStat(id, id, LocalDateTime.parse(at), status, assignee, LocalDateTime.parse(at).minusDays(3), null);
    }

    @Test
    @DisplayName("#44 차종: 모델명 그대로·빈 값은 null(미입력), 방문 = 외부만 있는 날 제외 (차량, 날짜) / 제조사·연료는 NOT_AVAILABLE")
    void byModel() {
        List<MaintenanceRecordRef> all = List.of(
            rec(1, 1, "2026-11-02", "REPLACE", null), rec(1, 2, "2026-11-02", "INSPECT", null), rec(2, 1, "2026-11-03", "REPLACE", null),
            rec(3, 1, "2026-11-04", "EXTERNAL", null), rec(4, 1, "2026-11-05", "REPLACE", null));
        Map<Long, VehicleRef> refs = Map.of(1L, ref(1, "아반떼", 2018), 2L, ref(2, " 아반떼 ", 2019), 3L, ref(3, "쏘나타", 2020), 4L, ref(4, "", 2020));
        ReportResponse.Vehicles v = ReportMaintenance.vehicles(all, START, TODAY, refs, Map.of(), List.of());
        assertThat(v.byModel()).containsExactly(new ReportResponse.ModelCount("아반떼", 2, 2, 3), new ReportResponse.ModelCount(null, 1, 1, 1),
            new ReportResponse.ModelCount("쏘나타", 1, 0, 1));
        assertThat(v.makerFuel()).isEqualTo("NOT_AVAILABLE");
    }

    @Test
    @DisplayName("#45 구간: 교체 5건 정확히면 싣고 4건이면 숨김, 연식·주행거리 미기록은 unknown, 구간 [from, from+4]·[0, 49999]")
    void bands() {
        List<MaintenanceRecordRef> all = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            all.add(rec(1, 1, "2026-11-0" + (i + 1), "REPLACE", 40_000 + i));      // 2015~2019년식 5건, 주행 0~4.9만 5건
        }
        for (int i = 0; i < 4; i++) {
            all.add(rec(2, 2, "2026-11-1" + i, "REPLACE", 60_000));                 // 2020~2024년식 4건 → 숨김
        }
        all.add(rec(3, 1, "2026-11-20", "REPLACE", null));                           // 연식 없음·주행 없음
        Map<Long, VehicleRef> refs = Map.of(1L, ref(1, "a", 2017), 2L, ref(2, "b", 2021), 3L, ref(3, "c", null));
        ReportResponse.Vehicles v = ReportMaintenance.vehicles(all, START, TODAY, refs, Map.of(1L, "엔진오일"), List.of());
        assertThat(v.yearBands()).containsExactly(new ReportResponse.Band(2015, 2019, 5, List.of(new ReportResponse.BandItem(1, "엔진오일", 5))));
        assertThat(v.hiddenYearBands()).isEqualTo(1);
        assertThat(v.unknownYear()).isEqualTo(1);
        assertThat(v.mileageBands()).extracting(ReportResponse.Band::from, ReportResponse.Band::to).containsExactly(org.assertj.core.groups.Tuple.tuple(0, 49_999));
        assertThat(v.hiddenMileageBands()).isEqualTo(1);
        assertThat(v.unknownMileage()).isEqualTo(1);
    }

    @Test
    @DisplayName("#46 누적 상위: 활성 차량만, 방문(외부 제외 날짜) 많은 순 → 최근 방문, 방문 0인 차량은 빼기")
    void top() {
        List<MaintenanceRecordRef> all = List.of(rec(1, 1, "2026-01-02", "REPLACE", null), rec(1, 1, "2026-06-02", "INSPECT", null),
            rec(2, 1, "2026-03-02", "REPLACE", null), rec(2, 2, "2026-09-02", "REPLACE", null), rec(3, 1, "2026-11-02", "REPLACE", null),
            rec(3, 1, "2026-11-03", "REPLACE", null), rec(4, 1, "2026-11-04", "EXTERNAL", null));
        Map<Long, VehicleSummary> workable = Map.of(1L, vs(1), 2L, vs(2), 4L, vs(4)); // 3은 비활성
        List<ReportResponse.TopVehicle> top = ReportMaintenance.top(all, workable, Map.of(1L, ref(1, "아반떼", 2018)));
        assertThat(top).extracting(ReportResponse.TopVehicle::vehicleId).containsExactly(2L, 1L);
        assertThat(top.get(1).model()).isEqualTo("아반떼");
    }

    private static VehicleSummary vs(long id) {
        return new VehicleSummary(id, "P" + id, id * 10, "고객" + id, "010", true);
    }

    @Test
    @DisplayName("요약: 정비는 반복 교체를 먼저, 차종은 모델명 그대로·제조사·연료 없음, 구간은 공식 주기·고장률이 아님을 밝힌다")
    void summaries() {
        ReportResponse.Maintenance m = new ReportResponse.Maintenance(Map.of("REPLACE", 6L, "INSPECT", 2L, "EXTERNAL", 0L, "DECLINE", 1L),
            Map.of("REPLACE", 0L, "INSPECT", 0L, "EXTERNAL", 0L, "DECLINE", 0L), new ReportResponse.RepeatReplacements(2, 1, List.of()),
            new ReportResponse.Recovery(0, 0, null, 1));
        ReportResponse.Vehicles v = new ReportResponse.Vehicles(List.of(new ReportResponse.ModelCount(null, 3, 4, 5)), 0,
            List.of(new ReportResponse.Band(2015, 2019, 6, List.of())), 0, 0, List.of(), 0, 0, List.of(), "NOT_AVAILABLE");
        List<ReportResponse.ChartSummary> s = ReportNarrator.summarize(base(m, v));
        assertThat(s.get(10).sentences()).containsExactly("정비 기록 9건 중 교체가 6건, 거절이 1건입니다.",
            "180일 안에 같은 항목을 다시 교체한 기록이 2건 있어 차량별 정비 이력을 확인해 보세요.");
        assertThat(s.get(11).sentences()).containsExactly("방문이 가장 많은 차종은 모델명 미입력(4회)입니다.",
            "제조사·연료 정보가 차량 기록에 없어 차종은 입력한 모델명 그대로 묶었습니다.");
        assertThat(s.get(12).sentences()).containsExactly("교체 기록이 가장 많은 연식 구간은 2015~2019년식(6건)입니다.",
            "정비소에 쌓인 사례일 뿐 제조사 권장 주기나 고장률이 아닙니다.");

        // 오늘이 포함된 기간에 기록이 줄면 단정하지 않는다(base는 includesToday true)
        ReportResponse.Maintenance fewer = new ReportResponse.Maintenance(Map.of("REPLACE", 1L, "INSPECT", 1L, "EXTERNAL", 0L, "DECLINE", 0L),
            Map.of("REPLACE", 4L, "INSPECT", 2L, "EXTERNAL", 0L, "DECLINE", 0L), new ReportResponse.RepeatReplacements(0, 0, List.of()),
            new ReportResponse.Recovery(0, 0, null, 0));
        assertThat(ReportNarrator.summarize(base(fewer, v)).get(10).sentences().get(1))
            .isEqualTo("직전 30일보다 정비 기록이 4건 적지만, 오늘이 포함된 기간이라 더 늘 수 있습니다.");
        // 외부 기록만(방문 0)이면 차종 문장 대신 0건 문장
        ReportResponse.Vehicles externalOnly = new ReportResponse.Vehicles(List.of(new ReportResponse.ModelCount("쏘나타", 1, 0, 1)), 0,
            List.of(), 0, 0, List.of(), 0, 0, List.of(), "NOT_AVAILABLE");
        assertThat(ReportNarrator.summarize(base(m, externalOnly)).get(11).sentences()).containsExactly("이 기간 방문 기록이 없습니다.");

        ReportResponse.Vehicles hidden = new ReportResponse.Vehicles(List.of(), 0, List.of(), 2, 0, List.of(), 1, 0, List.of(), "NOT_AVAILABLE");
        assertThat(ReportNarrator.summarize(base(m, hidden)).get(12).sentences())
            .containsExactly("구간마다 교체 기록이 5건 미만이라 연식·주행거리별 사례는 보이지 않습니다.");
    }

    private static ReportResponse base(ReportResponse.Maintenance m, ReportResponse.Vehicles v) {
        Map<String, Long> zero = Map.of("SAME_DAY", 0L, "D1_2", 0L, "D3_7", 0L, "D8_PLUS", 0L);
        ReportResponse.Reservations res = new ReportResponse.Reservations(0, Map.of(), Map.of(), null, null, 0, 0, 0, 0);
        return new ReportResponse(new ReportResponse.Period(START, TODAY, 30), new ReportResponse.Period(START.minusDays(30), START.minusDays(1), 30),
            res, List.of(), List.of(), List.of(), List.of(), new ReportResponse.Visits(0, 0, 0, 0, null),
            new ReportResponse.Contacts(0, Map.of(), Map.of(), 0, null), new ReportResponse.CanceledNotRebooked(0, List.of()),
            new ReportResponse.Cancellations(0, 0, 0, null, zero, null, 0), List.of(), List.of(), List.of(), true,
            List.of(ReportNarrator.compareCount("RESERVATIONS", 0, 0)), List.of(), List.of(), null, m, List.of(), v);
    }
}
