package com.wanted.chagok.screen.businesshours.service;

import com.wanted.chagok.domain.account.api.StaffReader;
import com.wanted.chagok.domain.customer.api.CustomerReader;
import com.wanted.chagok.domain.customer.api.VehicleSummary;
import com.wanted.chagok.domain.reservation.api.ReservationReader;
import com.wanted.chagok.domain.reservation.api.ReservationSlots;
import com.wanted.chagok.domain.reservation.api.ReservationStat;
import com.wanted.chagok.domain.shop.api.BusinessCalendar;
import com.wanted.chagok.domain.shop.api.BusinessHoursView;
import com.wanted.chagok.domain.shop.api.ClosureView;
import com.wanted.chagok.domain.shop.api.HoursConflictReason;
import com.wanted.chagok.domain.shop.api.ShopHoursEditor;
import com.wanted.chagok.domain.shop.api.ShopReader;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.screen.businesshours.dto.BusinessHoursRequest;
import com.wanted.chagok.screen.businesshours.dto.BusinessHoursSaveResponse;
import com.wanted.chagok.screen.businesshours.dto.ClosureRequest;
import com.wanted.chagok.screen.businesshours.dto.ClosureSaveResponse;
import com.wanted.chagok.screen.businesshours.dto.ConflictList;
import com.wanted.chagok.screen.businesshours.dto.HoursConflict;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * API 70 운영시간 저장·71 임시 휴무 추가 (P2-E1 계약 1장). 저장은 {@code shop.api ShopHoursEditor}가 하고, 이 클래스는 저장한 운영시간
 * ({@code ShopReader.findCalendar} — 판정 한 곳)에 걸리는 오늘 이후 「예약」(RESERVED) 예약을 찾아 차량·고객·담당 이름을 붙인다.
 * 예약은 자동 취소·변경하지 않는다(안내만). 같은 트랜잭션이라 저장이 실패하면 아무것도 바뀌지 않는다.
 */
@Service
@Transactional
public class BusinessHoursScreenService {

    static final int CONFLICT_LIMIT = 50;
    // 예약 일시 상한(끝 없는 범위). MySQL DATETIME의 마지막 해
    private static final LocalDateTime FAR_FUTURE = LocalDateTime.of(9999, 12, 31, 0, 0);
    private static final String RESERVED = "RESERVED";

    private final ShopHoursEditor hoursEditor;
    private final ShopReader shopReader;
    private final ReservationReader reservationReader;
    private final CustomerReader customerReader;
    private final StaffReader staffReader;
    private final Clock clock;

    public BusinessHoursScreenService(ShopHoursEditor hoursEditor, ShopReader shopReader, ReservationReader reservationReader,
                                      CustomerReader customerReader, StaffReader staffReader, Clock clock) {
        this.hoursEditor = hoursEditor;
        this.shopReader = shopReader;
        this.reservationReader = reservationReader;
        this.customerReader = customerReader;
        this.staffReader = staffReader;
        this.clock = clock;
    }

    /** API 70: 저장 뒤 지금 시각부터 걸리는 예약(사용자 결정 2026-12-04 — 오늘 이미 지난 시각의 예약은 손댈 수 없어 안내하지 않는다). */
    public BusinessHoursSaveResponse saveHours(LoginStaff staff, BusinessHoursRequest request) {
        long shopId = staff.shopId();
        BusinessHoursView saved = hoursEditor.saveHours(shopId, staff.staffId(), request.weekdays(), request.version());
        return BusinessHoursSaveResponse.of(saved, conflicts(shopId, LocalDateTime.now(clock), FAR_FUTURE));
    }

    /** API 71: 그날 걸리는 예약(오늘이면 지금 시각부터, 70과 같은 기준). 운영시간이 미설정이면 예약 시각을 제한하지 않으므로 걸리는 예약도 없다(계약 2장 16·19와 같은 기준). */
    public ClosureSaveResponse addClosure(LoginStaff staff, ClosureRequest request) {
        long shopId = staff.shopId();
        ClosureView saved = hoursEditor.addClosure(shopId, staff.staffId(), request.date(), request.reason());
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDateTime dayStart = saved.date().atStartOfDay();
        ConflictList conflicts = conflicts(shopId, dayStart.isBefore(now) ? now : dayStart, saved.date().plusDays(1).atStartOfDay());
        return new ClosureSaveResponse(saved.date(), saved.reason(), conflicts.items(), conflicts.count());
    }

    private ConflictList conflicts(long shopId, LocalDateTime from, LocalDateTime toExclusive) {
        Optional<BusinessCalendar> calendar = shopReader.findCalendar(shopId);
        if (calendar.isEmpty()) {
            return new ConflictList(List.of(), 0);
        }
        record Hit(ReservationStat reservation, HoursConflictReason reason) {
        }
        // LIMIT: 지금부터 끝(9999-12-31)까지 그 정비소 예약을 모두 읽은 뒤 RESERVED·걸린 것만 거르고 50건으로 자른다.
        // 미래 예약이 아주 많은 정비소에서만 부담 — 그때 reservation.api에 상태·범위 조건 조회를 더한다(PR 본문 「단순화 기록」)
        List<Hit> hits = reservationReader.findStatsInPeriod(shopId, from, toExclusive).stream()
            .filter(r -> RESERVED.equals(r.status()))
            // D-21 개정(08 0.4): 여러 칸 예약은 차지하는 칸마다 보고 가장 이른 걸린 칸의 이유 — 16·19와 같은 판정
            .map(r -> ReservationSlots.starts(r.reservedAt(), r.slotCount()).stream()
                .map(slot -> calendar.get().conflictAt(slot))
                .flatMap(Optional::stream)
                .findFirst()
                .map(reason -> new Hit(r, reason)))
            .flatMap(Optional::stream)
            .sorted(Comparator.comparing((Hit h) -> h.reservation().reservedAt())
                .thenComparingLong(h -> h.reservation().reservationId()))
            .toList();
        List<Hit> shown = hits.stream().limit(CONFLICT_LIMIT).toList();
        Map<Long, VehicleSummary> vehicles = customerReader.findVehicleSummaries(shopId,
            shown.stream().map(h -> h.reservation().vehicleId()).distinct().toList());
        Map<Long, String> names = staffReader.findNames(shopId,
            shown.stream().map(h -> h.reservation().assigneeId()).distinct().toList());
        List<HoursConflict> items = shown.stream().map(h -> {
            ReservationStat r = h.reservation();
            VehicleSummary vehicle = vehicles.get(r.vehicleId());
            return new HoursConflict(r.reservationId(), r.reservedAt(), r.vehicleId(),
                vehicle == null ? null : vehicle.plateNumber(), vehicle == null ? null : vehicle.customerName(),
                names.get(r.assigneeId()), h.reason().name());
        }).toList();
        return new ConflictList(items, hits.size());
    }
}
