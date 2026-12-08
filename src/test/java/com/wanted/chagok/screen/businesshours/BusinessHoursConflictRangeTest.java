package com.wanted.chagok.screen.businesshours;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.wanted.chagok.domain.account.api.StaffReader;
import com.wanted.chagok.domain.customer.api.CustomerReader;
import com.wanted.chagok.domain.reservation.api.ReservationReader;
import com.wanted.chagok.domain.reservation.api.ReservationStat;
import com.wanted.chagok.domain.shop.api.BusinessCalendar;
import com.wanted.chagok.domain.shop.api.BusinessHoursView;
import com.wanted.chagok.domain.shop.api.ClosureView;
import com.wanted.chagok.domain.shop.api.ShopHoursEditor;
import com.wanted.chagok.domain.shop.api.ShopReader;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.auth.StaffRole;
import com.wanted.chagok.screen.businesshours.dto.BusinessHoursRequest;
import com.wanted.chagok.screen.businesshours.dto.BusinessHoursSaveResponse;
import com.wanted.chagok.screen.businesshours.dto.ClosureRequest;
import com.wanted.chagok.screen.businesshours.dto.HoursConflict;
import com.wanted.chagok.screen.businesshours.service.BusinessHoursScreenService;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 70·71 걸린 예약을 찾는 범위(사용자 결정 2026-12-04): 지금 시각부터. 오늘 이미 지난 시각의 예약은 손댈 수 없어 안내하지 않는다.
 * 71은 그날 하루(오늘이면 지금부터). 판정 자체는 {@code BusinessCalendarTest}, 실제 조회·격리는 {@code ShopProfileDbTest}. DB 없음.
 */
class BusinessHoursConflictRangeTest {

    private static final long SHOP = 1L;
    // 2026-12-04 14:10 서울
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 4, 14, 10);
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-04T05:10:00Z"), ZoneId.of("Asia/Seoul"));
    private final ShopHoursEditor editor = mock(ShopHoursEditor.class);
    private final ShopReader shopReader = mock(ShopReader.class);
    private final ReservationReader reservationReader = mock(ReservationReader.class);
    private final BusinessHoursScreenService service = new BusinessHoursScreenService(editor, shopReader, reservationReader,
        mock(CustomerReader.class), mock(StaffReader.class), clock);
    private final LoginStaff owner = new LoginStaff(10, SHOP, StaffRole.OWNER);

    private void configured() {
        when(shopReader.findCalendar(SHOP)).thenReturn(Optional.of(new BusinessCalendar(Map.of(), Map.of())));
        when(reservationReader.findStatsInPeriod(anyLong(), any(), any())).thenReturn(List.of());
    }

    @Test
    @DisplayName("70: 지금 시각부터 끝까지")
    void saveHoursFromNow() {
        configured();
        when(editor.saveHours(anyLong(), anyLong(), any(), any()))
            .thenReturn(new BusinessHoursView(true, List.of(), List.of(), 1, LocalDate.of(2026, 12, 4)));

        service.saveHours(owner, new BusinessHoursRequest(List.of(), 0));

        verify(reservationReader).findStatsInPeriod(SHOP, NOW, LocalDateTime.of(9999, 12, 31, 0, 0));
    }

    @Test
    @DisplayName("71: 오늘이면 지금부터 내일 0시 전까지, 다른 날이면 그날 0시부터")
    void closureRange() {
        configured();
        LocalDate today = NOW.toLocalDate();
        LocalDate later = today.plusDays(3);
        when(editor.addClosure(anyLong(), anyLong(), any(), isNull()))
            .thenAnswer(inv -> new ClosureView(inv.getArgument(2), null));

        service.addClosure(owner, new ClosureRequest(today, null));
        verify(reservationReader).findStatsInPeriod(SHOP, NOW, today.plusDays(1).atStartOfDay());

        service.addClosure(owner, new ClosureRequest(later, null));
        verify(reservationReader).findStatsInPeriod(SHOP, later.atStartOfDay(), later.plusDays(1).atStartOfDay());
    }

    // 2026-12-05(토) 09:00~18:00, 휴게 12:00~13:00 — 여러 칸 예약 판정(D-21 개정, 08 0.4)에 쓴다
    private static final LocalDate SAT = LocalDate.of(2026, 12, 5);

    private void configuredWith(List<ReservationStat> reservations) {
        BusinessCalendar.Day open = new BusinessCalendar.Day(false, LocalTime.of(9, 0), LocalTime.of(18, 0),
            LocalTime.of(12, 0), LocalTime.of(13, 0));
        Map<DayOfWeek, BusinessCalendar.Day> weekdays = new EnumMap<>(DayOfWeek.class);
        for (DayOfWeek d : DayOfWeek.values()) {
            weekdays.put(d, open);
        }
        when(shopReader.findCalendar(SHOP)).thenReturn(Optional.of(new BusinessCalendar(weekdays, Map.of())));
        when(reservationReader.findStatsInPeriod(anyLong(), any(), any())).thenReturn(reservations);
        when(editor.saveHours(anyLong(), anyLong(), any(), any()))
            .thenReturn(new BusinessHoursView(true, List.of(), List.of(), 1, LocalDate.of(2026, 12, 4)));
    }

    private static ReservationStat reserved(long id, LocalDateTime at, int slotCount) {
        return new ReservationStat(id, 100 + id, at, "RESERVED", 10, NOW, null, null, null, slotCount);
    }

    @Test
    @DisplayName("70 소요 칸(D-21 개정): 뒤 칸만 닫는 시각에 걸려도 안내 — 17:00 3칸(18:00 칸)은 OUTSIDE_HOURS, 17:00 2칸(18:00에 끝)은 통과")
    void saveHoursLaterSlotConflict() {
        configuredWith(List.of(
            reserved(1, SAT.atTime(17, 0), 3),
            reserved(2, SAT.atTime(17, 0), 2),
            reserved(3, SAT.atTime(10, 0), 1)));

        BusinessHoursSaveResponse response = service.saveHours(owner, new BusinessHoursRequest(List.of(), 0));

        assertThat(response.conflicts()).extracting(HoursConflict::reservationId, HoursConflict::reason)
            .containsExactly(tuple(1L, "OUTSIDE_HOURS"));
        assertThat(response.conflictCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("70 소요 칸(D-21 개정): 여러 칸이 걸리면 가장 이른 걸린 칸의 이유 하나 — 11:30 4칸은 12:00 BREAK(13:00 이후 칸은 보지 않음)")
    void saveHoursEarliestSlotReason() {
        configuredWith(List.of(
            reserved(1, SAT.atTime(11, 30), 4),
            reserved(2, SAT.atTime(11, 0), 2)));

        BusinessHoursSaveResponse response = service.saveHours(owner, new BusinessHoursRequest(List.of(), 0));

        // 11:00 2칸(11:00·11:30)은 휴게 전에 끝나 통과
        assertThat(response.conflicts()).extracting(HoursConflict::reservationId, HoursConflict::reason)
            .containsExactly(tuple(1L, "BREAK"));
    }
}
