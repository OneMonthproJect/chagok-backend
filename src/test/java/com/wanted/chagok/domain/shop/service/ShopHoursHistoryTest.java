package com.wanted.chagok.domain.shop.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.wanted.chagok.domain.shop.api.BusinessCalendar;
import com.wanted.chagok.domain.shop.api.BusinessHoursHistory;
import com.wanted.chagok.domain.shop.api.HoursConflictReason;
import com.wanted.chagok.domain.shop.entity.Shop;
import com.wanted.chagok.domain.shop.entity.ShopChangeLog;
import com.wanted.chagok.domain.shop.entity.ShopClosure;
import com.wanted.chagok.domain.shop.repository.HoursRow;
import com.wanted.chagok.domain.shop.repository.ShopBusinessHoursRepository;
import com.wanted.chagok.domain.shop.repository.ShopChangeLogRepository;
import com.wanted.chagok.domain.shop.repository.ShopClosureRepository;
import com.wanted.chagok.domain.shop.repository.ShopRepository;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * API 58 영업시간 기준의 재료 — 날짜별 「그날 적용된」 운영시간 (chagok-backend#233). 운영시간을 바꿔도 지난 날짜 판정이 바뀌지 않고,
 * 처음 저장한 날 전은 「모름」, 이력 없이 들어간 값(시드)은 지금 값. DB 없음.
 */
class ShopHoursHistoryTest {

    private static final long SHOP = 1L;
    private final ShopRepository shopRepository = mock(ShopRepository.class);
    private final ShopBusinessHoursRepository hoursRepository = mock(ShopBusinessHoursRepository.class);
    private final ShopClosureRepository closureRepository = mock(ShopClosureRepository.class);
    private final ShopChangeLogRepository changeLogRepository = mock(ShopChangeLogRepository.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-06T01:00:00Z"), ZoneId.of("Asia/Seoul"));
    private final ShopHoursService service = new ShopHoursService(shopRepository, hoursRepository, closureRepository,
        mock(ShopChangeRecorder.class), changeLogRepository, clock);
    private final List<ShopChangeLog> logs = new ArrayList<>();

    private void shop(LocalDate effectiveFrom) {
        Shop shop = mock(Shop.class);
        when(shop.getHoursEffectiveFrom()).thenReturn(effectiveFrom);
        when(shopRepository.findById(SHOP)).thenReturn(Optional.of(shop));
        when(changeLogRepository.findByShopIdAndFieldStartingWithOrderByIdAsc(SHOP, ShopHoursService.HOURS_FIELD)).thenReturn(logs);
        when(closureRepository.findByShopIdAndClosureDateBetween(eq(SHOP), any(), any())).thenReturn(List.of());
    }

    /** 지금 운영시간: 월~토 09:00-18:00 휴게 12:00-13:00, 일 휴무 */
    private void currentRows() {
        List<HoursRow> rows = new ArrayList<>();
        for (DayOfWeek day : DayOfWeek.values()) {
            rows.add(day == DayOfWeek.SUNDAY ? new HoursRow(day, true, null, null, null, null)
                : new HoursRow(day, false, LocalTime.of(9, 0), LocalTime.of(18, 0), LocalTime.of(12, 0), LocalTime.of(13, 0)));
        }
        when(hoursRepository.findRowsByShopId(SHOP)).thenReturn(rows);
    }

    private void log(DayOfWeek day, String before, String after, String savedAt) {
        ShopChangeLog log = ShopChangeLog.of(SHOP, ShopChangeLog.STAFF, 10L, ShopHoursService.HOURS_FIELD + day.name(), before, after);
        ReflectionTestUtils.setField(log, "createdAt", java.time.LocalDateTime.parse(savedAt));
        logs.add(log);
    }

    @Test
    @DisplayName("운영시간 미설정(effectiveFrom 없음)이면 모든 날짜가 「모름」")
    void notConfigured() {
        shop(null);
        BusinessHoursHistory h = service.history(SHOP, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30));
        assertThat(h.effectiveFrom()).isNull();
        assertThat(h.days()).isEmpty();
    }

    @Test
    @DisplayName("처음 저장한 날 전은 「모름」, 그날부터 안다 — 그때 운영시간을 지어내지 않는다")
    void beforeEffectiveFromIsUnknown() {
        shop(LocalDate.of(2026, 11, 20));
        currentRows();
        BusinessHoursHistory h = service.history(SHOP, LocalDate.of(2026, 11, 16), LocalDate.of(2026, 11, 22));
        assertThat(h.known(LocalDate.of(2026, 11, 19))).isFalse();
        assertThat(h.known(LocalDate.of(2026, 11, 20))).isTrue();
        assertThat(h.days()).hasSize(3); // 20·21·22
        assertThatThrownBy(() -> h.conflictAt(LocalDate.of(2026, 11, 19).atTime(10, 0))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("이력이 없는 값(시드처럼 바로 넣은 값)은 지금 값 — 일요일 휴무, 휴게·영업시간 밖을 판정한다")
    void noLogUsesCurrentRows() {
        shop(LocalDate.of(2026, 11, 1));
        currentRows();
        BusinessHoursHistory h = service.history(SHOP, LocalDate.of(2026, 11, 29), LocalDate.of(2026, 11, 30));
        assertThat(h.open(LocalDate.of(2026, 11, 29))).isFalse(); // 일요일
        assertThat(h.conflictAt(LocalDate.of(2026, 11, 29).atTime(10, 0))).contains(HoursConflictReason.CLOSED_DAY);
        assertThat(h.conflictAt(LocalDate.of(2026, 11, 30).atTime(12, 30))).contains(HoursConflictReason.BREAK);
        assertThat(h.conflictAt(LocalDate.of(2026, 11, 30).atTime(18, 0))).contains(HoursConflictReason.OUTSIDE_HOURS);
        assertThat(h.conflictAt(LocalDate.of(2026, 11, 30).atTime(9, 0))).isEmpty();
    }

    @Test
    @DisplayName("운영시간을 바꿔도 지난 날짜는 그때 값 — 바꾼 날부터 새 값, 바꾸기 전 날짜는 이전 값(통계 왜곡 방지)")
    void changeAppliesFromSaveDate() {
        shop(LocalDate.of(2026, 11, 1));
        currentRows(); // 지금 월요일 09:00-18:00 휴게
        log(DayOfWeek.MONDAY, null, "10:00-20:00", "2026-11-01T09:00:00"); // 처음 저장
        log(DayOfWeek.MONDAY, "10:00-20:00", "휴무", "2026-11-17T15:00:00");
        log(DayOfWeek.MONDAY, "휴무", "09:00-18:00 휴게 12:00-13:00", "2026-11-24T08:00:00");
        BusinessHoursHistory h = service.history(SHOP, LocalDate.of(2026, 11, 9), LocalDate.of(2026, 11, 30));
        // 11-09(월) = 첫 값: 19:00은 영업 안, 09:00은 영업 전
        assertThat(h.conflictAt(LocalDate.of(2026, 11, 9).atTime(19, 0))).isEmpty();
        assertThat(h.conflictAt(LocalDate.of(2026, 11, 9).atTime(9, 0))).contains(HoursConflictReason.OUTSIDE_HOURS);
        // 11-16(월) = 바꾸기 전날까지 첫 값 그대로, 11-17(화) 저장은 월요일 칸이라 11-23(월)부터 휴무
        assertThat(h.open(LocalDate.of(2026, 11, 16))).isTrue();
        assertThat(h.open(LocalDate.of(2026, 11, 23))).isFalse();
        // 11-24(화)에 다시 바꿈 → 11-30(월) = 지금 값(휴게)
        assertThat(h.conflictAt(LocalDate.of(2026, 11, 30).atTime(12, 0))).contains(HoursConflictReason.BREAK);
    }

    @Test
    @DisplayName("기간이 처음 이력보다 앞이면(저장 시각이 effectiveFrom 뒤 날짜) 첫 변경의 이전 값, 이전 값이 비면 「모름」")
    void beforeFirstLogUsesBeforeValueOrUnknown() {
        shop(LocalDate.of(2026, 11, 1));
        currentRows();
        log(DayOfWeek.TUESDAY, "08:00-17:00", "09:00-18:00 휴게 12:00-13:00", "2026-11-20T10:00:00");
        log(DayOfWeek.WEDNESDAY, null, "09:00-18:00 휴게 12:00-13:00", "2026-11-20T10:00:00");
        BusinessHoursHistory h = service.history(SHOP, LocalDate.of(2026, 11, 10), LocalDate.of(2026, 11, 12));
        assertThat(h.conflictAt(LocalDate.of(2026, 11, 10).atTime(8, 0))).isEmpty(); // 화 = 이전 값 08:00-17:00
        assertThat(h.known(LocalDate.of(2026, 11, 11))).isFalse(); // 수 = 이전 값 없음 → 모름
        assertThat(h.known(LocalDate.of(2026, 11, 12))).isTrue(); // 목 = 이력 없음 → 지금 값
    }

    @Test
    @DisplayName("임시 휴무는 그 날짜만 휴무(지난 날짜 포함), 형식이 다른 이력 값은 「모름」")
    void closuresAndBadValues() {
        shop(LocalDate.of(2026, 11, 1));
        currentRows();
        when(closureRepository.findByShopIdAndClosureDateBetween(eq(SHOP), any(), any()))
            .thenReturn(List.of(ShopClosure.of(SHOP, LocalDate.of(2026, 11, 18), "공사")));
        log(DayOfWeek.THURSDAY, null, "아무 글자", "2026-11-01T09:00:00");
        BusinessHoursHistory h = service.history(SHOP, LocalDate.of(2026, 11, 17), LocalDate.of(2026, 11, 19));
        assertThat(h.open(LocalDate.of(2026, 11, 18))).isFalse();
        assertThat(h.conflictAt(LocalDate.of(2026, 11, 18).atTime(10, 0))).contains(HoursConflictReason.CLOSURE);
        assertThat(h.open(LocalDate.of(2026, 11, 17))).isTrue();
        assertThat(h.known(LocalDate.of(2026, 11, 19))).isFalse();
    }

    @Test
    @DisplayName("이력 글자 ↔ 운영시간: 저장할 때 남기는 세 모양을 그대로 되살린다")
    void parseDescribed() {
        assertThat(ShopHoursService.parse("휴무")).contains(new BusinessCalendar.Day(true, null, null, null, null));
        assertThat(ShopHoursService.parse("09:00-18:00")).contains(new BusinessCalendar.Day(false, LocalTime.of(9, 0), LocalTime.of(18, 0), null, null));
        assertThat(ShopHoursService.parse("09:30-18:30 휴게 12:00-13:00"))
            .contains(new BusinessCalendar.Day(false, LocalTime.of(9, 30), LocalTime.of(18, 30), LocalTime.of(12, 0), LocalTime.of(13, 0)));
        assertThat(ShopHoursService.parse(null)).isEmpty();
        assertThat(ShopHoursService.parse("25:00-26:00")).isEmpty();
        assertThat(ShopHoursService.parse("09:00~18:00")).isEmpty();
    }
}
