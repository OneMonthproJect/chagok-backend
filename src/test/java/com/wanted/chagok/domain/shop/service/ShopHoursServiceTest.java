package com.wanted.chagok.domain.shop.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.wanted.chagok.domain.shop.api.WeekdayHoursInput;
import com.wanted.chagok.domain.shop.dto.ShopTodayResponse;
import com.wanted.chagok.domain.shop.entity.ShopClosure;
import com.wanted.chagok.domain.shop.repository.HoursRow;
import com.wanted.chagok.domain.shop.repository.ShopBusinessHoursRepository;
import com.wanted.chagok.domain.shop.repository.ShopClosureRepository;
import com.wanted.chagok.domain.shop.repository.ShopRepository;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.global.response.ApiResponse.FieldErrorDetail;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * API 70·71 검증(400): 칸마다 문구 하나, FE {@code weekdayErrors}와 같은 규칙·문구 (P2-E1 계약 2장). 검증에 걸리면 정비소 행을 잠그지도
 * 저장하지도 않는다(400 → 409 순서). DB 없음.
 */
class ShopHoursServiceTest {

    private final ShopRepository shopRepository = mock(ShopRepository.class);
    private final ShopBusinessHoursRepository hoursRepository = mock(ShopBusinessHoursRepository.class);
    private final ShopClosureRepository closureRepository = mock(ShopClosureRepository.class);
    // 2026-12-04 10:00 서울
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-04T01:00:00Z"), ZoneId.of("Asia/Seoul"));
    private final ShopHoursService service = new ShopHoursService(shopRepository, hoursRepository, closureRepository,
        mock(ShopChangeRecorder.class), mock(com.wanted.chagok.domain.shop.repository.ShopChangeLogRepository.class), clock);

    private static WeekdayHoursInput open(DayOfWeek day, String open, String close, String breakStart, String breakEnd) {
        return new WeekdayHoursInput(day.name(), false, open, close, breakStart, breakEnd);
    }

    private static List<WeekdayHoursInput> week() {
        List<WeekdayHoursInput> days = new ArrayList<>();
        for (DayOfWeek day : DayOfWeek.values()) {
            days.add(day == DayOfWeek.SUNDAY ? new WeekdayHoursInput(day.name(), true, null, null, null, null)
                : open(day, "09:00", "18:00", "12:00", "13:00"));
        }
        return days;
    }

    private static List<WeekdayHoursInput> weekWithMonday(WeekdayHoursInput monday) {
        List<WeekdayHoursInput> days = week();
        days.set(0, monday);
        return days;
    }

    private List<FieldErrorDetail> errorsOf(List<WeekdayHoursInput> weekdays, Integer version) {
        Throwable thrown = org.assertj.core.api.Assertions.catchThrowable(() -> service.saveHours(1, 10, weekdays, version));
        assertThat(thrown).isInstanceOf(BusinessException.class);
        BusinessException e = (BusinessException) thrown;
        assertThat(e.code()).isEqualTo(ErrorCode.INVALID_INPUT);
        verify(shopRepository, never()).findForUpdate(anyLong());
        verify(hoursRepository, never()).save(any());
        return e.fieldErrors();
    }

    @Test
    @DisplayName("요일이 7개가 아니거나 월~일 순서가 아니면 weekdays 「7개 요일을 모두 정해 주세요.」, version 없으면 「필수 입력입니다.」")
    void weekdaysAndVersion() {
        assertThat(errorsOf(null, 0)).containsExactly(new FieldErrorDetail("weekdays", "7개 요일을 모두 정해 주세요."));
        assertThat(errorsOf(week().subList(0, 6), 0)).containsExactly(new FieldErrorDetail("weekdays", "7개 요일을 모두 정해 주세요."));
        List<WeekdayHoursInput> swapped = week();
        swapped.set(0, week().get(1));
        swapped.set(1, week().get(0));
        assertThat(errorsOf(swapped, 0)).containsExactly(new FieldErrorDetail("weekdays", "7개 요일을 모두 정해 주세요."));
        assertThat(errorsOf(week(), null)).containsExactly(new FieldErrorDetail("version", "필수 입력입니다."));
    }

    @Test
    @DisplayName("30분 단위가 아니거나 24:00이면 「30분 단위로 골라 주세요.」, 비면 「필수 입력입니다.」, 휴무 여부 없음도 필수")
    void halfHourAndRequired() {
        assertThat(errorsOf(weekWithMonday(open(DayOfWeek.MONDAY, "09:15", "24:00", null, null)), 0)).containsExactly(
            new FieldErrorDetail("weekdays[0].openTime", "30분 단위로 골라 주세요."),
            new FieldErrorDetail("weekdays[0].closeTime", "30분 단위로 골라 주세요."));
        assertThat(errorsOf(weekWithMonday(open(DayOfWeek.MONDAY, null, "", null, null)), 0)).containsExactly(
            new FieldErrorDetail("weekdays[0].openTime", "필수 입력입니다."),
            new FieldErrorDetail("weekdays[0].closeTime", "필수 입력입니다."));
        assertThat(errorsOf(weekWithMonday(new WeekdayHoursInput("MONDAY", null, null, null, null, null)), 0))
            .containsExactly(new FieldErrorDetail("weekdays[0].closed", "필수 입력입니다."));
    }

    @Test
    @DisplayName("시작 ≥ 종료는 closeTime 「종료 시각은 시작 시각보다 늦어야 합니다.」(자정 넘김 불가)")
    void timeOrder() {
        assertThat(errorsOf(weekWithMonday(open(DayOfWeek.MONDAY, "18:00", "09:00", null, null)), 0))
            .containsExactly(new FieldErrorDetail("weekdays[0].closeTime", "종료 시각은 시작 시각보다 늦어야 합니다."));
        assertThat(errorsOf(weekWithMonday(open(DayOfWeek.MONDAY, "09:00", "09:00", null, null)), 0))
            .containsExactly(new FieldErrorDetail("weekdays[0].closeTime", "종료 시각은 시작 시각보다 늦어야 합니다."));
    }

    @Test
    @DisplayName("휴게: 한쪽만 있으면 빈 칸 필수, 시작 ≥ 종료는 breakEnd, 영업시간 밖이면 breakStart 「휴게시간은 영업시간 안에 있어야 합니다.」")
    void breakRules() {
        assertThat(errorsOf(weekWithMonday(open(DayOfWeek.MONDAY, "09:00", "18:00", "12:00", null)), 0))
            .containsExactly(new FieldErrorDetail("weekdays[0].breakEnd", "필수 입력입니다."));
        assertThat(errorsOf(weekWithMonday(open(DayOfWeek.MONDAY, "09:00", "18:00", "13:00", "12:00")), 0))
            .containsExactly(new FieldErrorDetail("weekdays[0].breakEnd", "휴게 종료는 휴게 시작보다 늦어야 합니다."));
        assertThat(errorsOf(weekWithMonday(open(DayOfWeek.MONDAY, "09:00", "18:00", "08:30", "10:00")), 0))
            .containsExactly(new FieldErrorDetail("weekdays[0].breakStart", "휴게시간은 영업시간 안에 있어야 합니다."));
        assertThat(errorsOf(weekWithMonday(open(DayOfWeek.MONDAY, "09:00", "18:00", "17:30", "18:30")), 0))
            .containsExactly(new FieldErrorDetail("weekdays[0].breakStart", "휴게시간은 영업시간 안에 있어야 합니다."));
        // 영업시간 자체가 틀렸으면 휴게 범위는 판정하지 않는다 — 한 칸에 오류 하나
        assertThat(errorsOf(weekWithMonday(open(DayOfWeek.MONDAY, "18:00", "09:00", "07:00", "08:00")), 0))
            .containsExactly(new FieldErrorDetail("weekdays[0].closeTime", "종료 시각은 시작 시각보다 늦어야 합니다."));
    }

    @Test
    @DisplayName("휴무 요일은 시각을 보지 않는다(잘못된 시각이 와도 400 아님) — 검증을 통과해 행 잠금으로 간다")
    void closedDayIgnoresTimes() {
        List<WeekdayHoursInput> days = weekWithMonday(new WeekdayHoursInput("MONDAY", true, "99:99", "x", null, null));
        // 검증 통과 → 정비소 행 잠금(mock은 빈 값) → 404. 400이 아니라는 것만 본다
        assertThatThrownBy(() -> service.saveHours(1, 10, days, 0))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.NOT_FOUND));
    }

    @Test
    @DisplayName("71: 날짜 없음 「필수 입력입니다.」, 어제 「오늘 이후 날짜를 골라 주세요.」, 사유 51자 「50자 이하로 입력해 주세요.」 — 오늘은 통과")
    void closureValidation() {
        LocalDate today = LocalDate.of(2026, 12, 4);
        assertThatThrownBy(() -> service.addClosure(1, 10, null, null))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.fieldErrors())
                .containsExactly(new FieldErrorDetail("date", "필수 입력입니다.")));
        String longReason = "가".repeat(51);
        assertThatThrownBy(() -> service.addClosure(1, 10, today.minusDays(1), longReason))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.fieldErrors()).containsExactly(
                new FieldErrorDetail("date", "오늘 이후 날짜를 골라 주세요."),
                new FieldErrorDetail("reason", "50자 이하로 입력해 주세요.")));
        // 오늘·사유 50자는 검증 통과 → 정비소 행 잠금(mock은 빈 값) → 404
        assertThatThrownBy(() -> service.addClosure(1, 10, today, "가".repeat(50)))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.NOT_FOUND));
        verify(closureRepository, never()).save(any());
    }

    @Test
    @DisplayName("71: 날짜 상한은 QueryDateRange와 같다 — 9999-12-30 통과, 9999-12-31 「날짜를 확인해 주세요.」(그날 끝이 DATETIME 범위 밖, dyk816 리뷰)")
    void closureUpperBound() {
        assertThatThrownBy(() -> service.addClosure(1, 10, LocalDate.of(9999, 12, 31), null))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.fieldErrors())
                .containsExactly(new FieldErrorDetail("date", "날짜를 확인해 주세요.")));
        // 9999-12-30은 검증 통과 → 정비소 행 잠금(mock은 빈 값) → 404
        assertThatThrownBy(() -> service.addClosure(1, 10, LocalDate.of(9999, 12, 30), null))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.NOT_FOUND));
        verify(closureRepository, never()).save(any());
    }

    @Test
    @DisplayName("요일 이름은 DayOfWeek 이름(MONDAY~SUNDAY) 그대로다")
    void weekdayNames() {
        assertThat(Arrays.stream(DayOfWeek.values()).map(DayOfWeek::name))
            .containsExactly("MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY");
    }

    /** 금요일(오늘 2026-12-04)만 휴무 여부를 바꾼 7행 */
    private void hoursWithFriday(boolean fridayClosed) {
        List<HoursRow> rows = new ArrayList<>();
        for (DayOfWeek day : DayOfWeek.values()) {
            boolean closed = day == DayOfWeek.FRIDAY ? fridayClosed : day == DayOfWeek.SUNDAY;
            rows.add(closed ? new HoursRow(day, true, null, null, null, null)
                : new HoursRow(day, false, LocalTime.of(9, 0), LocalTime.of(18, 0), null, null));
        }
        when(hoursRepository.findRowsByShopId(1L)).thenReturn(rows);
    }

    @Test
    @DisplayName("67 today closedType(사용자 결정 2026-12-04): 정기 휴무 REGULAR·사유 null, 임시 휴무 CLOSURE·사유 그대로(없으면 null, 정기 휴무보다 먼저), 영업일 null")
    void todayClosedType() {
        LocalDate today = LocalDate.of(2026, 12, 4);
        hoursWithFriday(false);
        ShopTodayResponse open = service.today(1);
        assertThat(open.closed()).isFalse();
        assertThat(open.closedType()).isNull();
        assertThat(open.openTime()).isEqualTo("09:00");

        hoursWithFriday(true);
        ShopTodayResponse regular = service.today(1);
        assertThat(regular.closedType()).isEqualTo("REGULAR");
        assertThat(regular.closedReason()).isNull();

        when(closureRepository.findByShopIdAndClosureDateGreaterThanEqualOrderByClosureDateAsc(1L, today))
            .thenReturn(List.of(ShopClosure.of(1, today, null)));
        ShopTodayResponse closure = service.today(1);
        assertThat(closure.closed()).isTrue();
        assertThat(closure.closedType()).isEqualTo("CLOSURE");
        assertThat(closure.closedReason()).isNull();
        assertThat(closure.openTime()).isNull();
    }
}
