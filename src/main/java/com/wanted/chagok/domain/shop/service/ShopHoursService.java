package com.wanted.chagok.domain.shop.service;

import com.wanted.chagok.domain.shop.api.BusinessCalendar;
import com.wanted.chagok.domain.shop.api.BusinessHoursHistory;
import com.wanted.chagok.domain.shop.api.BusinessHoursView;
import com.wanted.chagok.domain.shop.api.ClosureView;
import com.wanted.chagok.domain.shop.api.ShopHoursEditor;
import com.wanted.chagok.domain.shop.api.WeekdayHoursInput;
import com.wanted.chagok.domain.shop.api.WeekdayHoursView;
import com.wanted.chagok.domain.shop.dto.ShopTodayResponse;
import com.wanted.chagok.domain.shop.entity.Shop;
import com.wanted.chagok.domain.shop.entity.ShopBusinessHours;
import com.wanted.chagok.domain.shop.entity.ShopChangeLog;
import com.wanted.chagok.domain.shop.entity.ShopClosure;
import com.wanted.chagok.domain.shop.repository.HoursRow;
import com.wanted.chagok.domain.shop.repository.ShopBusinessHoursRepository;
import com.wanted.chagok.domain.shop.repository.ShopChangeLogRepository;
import com.wanted.chagok.domain.shop.repository.ShopClosureRepository;
import com.wanted.chagok.domain.shop.repository.ShopRepository;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.global.response.ApiResponse.FieldErrorDetail;
import com.wanted.chagok.global.validation.QueryDateRange;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 운영시간·임시 휴무 (P2-E1 API 69·70·71·72, 계약 chagok-docs#335 issuecomment-7382745373). 검증 규칙·문구는 FE {@code shopProfileFlow}
 * {@code weekdayErrors}와 같다(한 칸에 문구 하나). 운영시간 판정({@link BusinessCalendar})의 재료도 여기서 만든다.
 */
@Service
@Transactional(readOnly = true)
public class ShopHoursService implements ShopHoursEditor {

    static final String REQUIRED = "필수 입력입니다.";
    static final String WEEKDAYS_REQUIRED = "7개 요일을 모두 정해 주세요.";
    static final String HALF_HOUR = "30분 단위로 골라 주세요.";
    static final String TIME_ORDER = "종료 시각은 시작 시각보다 늦어야 합니다.";
    static final String BREAK_ORDER = "휴게 종료는 휴게 시작보다 늦어야 합니다.";
    static final String BREAK_RANGE = "휴게시간은 영업시간 안에 있어야 합니다.";
    static final String CLOSURE_PAST = "오늘 이후 날짜를 골라 주세요.";
    /** {@link QueryDateRange}와 같은 문구 — 71은 그날 끝({@code date + 1일})으로 걸린 예약을 찾으므로 9999-12-31이면 DATETIME 범위를 넘는다 */
    static final String CLOSURE_RANGE = "날짜를 확인해 주세요.";
    static final String CLOSURE_REASON_MAX = "50자 이하로 입력해 주세요.";
    static final int CLOSURE_REASON_LIMIT = 50;

    /** 00:00~23:30, 30분 단위. 24:00·자정 넘김은 없다(제안 기본값 1) */
    private static final Pattern HALF_HOUR_TIME = Pattern.compile("^([01][0-9]|2[0-3]):(00|30)$");
    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");
    private static final DayOfWeek[] WEEK = DayOfWeek.values();
    /** 운영시간 이력의 칸 이름 앞부분(뒤에 요일) — 58이 이 이력으로 지난 날짜 운영시간을 되살린다 */
    static final String HOURS_FIELD = "businessHours.";
    private static final String CLOSED_TEXT = "휴무";
    private static final String BREAK_TEXT = " 휴게 ";
    private static final Pattern DESCRIBED = Pattern.compile("(\\d{2}:\\d{2})-(\\d{2}:\\d{2})(?: 휴게 (\\d{2}:\\d{2})-(\\d{2}:\\d{2}))?");

    private final ShopRepository shopRepository;
    private final ShopBusinessHoursRepository hoursRepository;
    private final ShopClosureRepository closureRepository;
    private final ShopChangeRecorder changeRecorder;
    private final ShopChangeLogRepository changeLogRepository;
    private final Clock clock;

    public ShopHoursService(ShopRepository shopRepository, ShopBusinessHoursRepository hoursRepository,
                            ShopClosureRepository closureRepository, ShopChangeRecorder changeRecorder,
                            ShopChangeLogRepository changeLogRepository, Clock clock) {
        this.shopRepository = shopRepository;
        this.hoursRepository = hoursRepository;
        this.closureRepository = closureRepository;
        this.changeRecorder = changeRecorder;
        this.changeLogRepository = changeLogRepository;
        this.clock = clock;
    }

    /** API 69. 미설정이면 {@code configured = false}, 요일 빈 목록. */
    public BusinessHoursView view(long shopId) {
        Shop shop = shopRepository.findById(shopId).orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        return view(shop);
    }

    private BusinessHoursView view(Shop shop) {
        List<ShopBusinessHours> rows = sortedRows(shop.getId());
        boolean configured = rows.size() == WEEK.length;
        List<WeekdayHoursView> weekdays = configured ? rows.stream().map(ShopHoursService::toView).toList() : List.of();
        List<ClosureView> closures = closureRepository
            .findByShopIdAndClosureDateGreaterThanEqualOrderByClosureDateAsc(shop.getId(), today()).stream()
            .map(c -> new ClosureView(c.getClosureDate(), c.getReason())).toList();
        return new BusinessHoursView(configured, weekdays, closures, shop.getHoursVersion(), shop.getHoursEffectiveFrom());
    }

    /** {@link com.wanted.chagok.domain.shop.api.ShopReader#findCalendar} 구현. 미설정이면 빈 값. */
    Optional<BusinessCalendar> calendar(long shopId) {
        // 관리 엔티티가 아니라 값으로 읽는다(HoursRow) — 19가 공유 잠금 뒤 다시 볼 때 1차 캐시가 70의 새 값을 가리지 않게
        List<HoursRow> rows = hoursRepository.findRowsByShopId(shopId);
        if (rows.size() != WEEK.length) {
            return Optional.empty();
        }
        Map<DayOfWeek, BusinessCalendar.Day> days = new EnumMap<>(DayOfWeek.class);
        for (HoursRow row : rows) {
            days.put(row.weekday(), new BusinessCalendar.Day(row.closed(), row.openTime(), row.closeTime(), row.breakStart(),
                row.breakEnd()));
        }
        Map<LocalDate, String> closures = new LinkedHashMap<>();
        for (ShopClosure c : closureRepository.findByShopIdAndClosureDateGreaterThanEqualOrderByClosureDateAsc(shopId, today())) {
            closures.put(c.getClosureDate(), c.getReason());
        }
        return Optional.of(new BusinessCalendar(Map.copyOf(days), closures));
    }

    /**
     * {@link com.wanted.chagok.domain.shop.api.ShopReader#findHoursHistory} 구현 (API 58 영업시간 기준, chagok-backend#233). 날짜 D의 운영시간은
     * 요일마다 ① D(포함)까지 마지막 변경의 이후 값 → ② 없으면 D 뒤 첫 변경의 이전 값 → ③ 그 요일 이력이 아예 없으면(시드처럼 이력 없이 들어간 값) 지금 값.
     * 이력은 값이 바뀐 요일만 남으므로(① 기준) 바뀌지 않은 요일은 앞 값이 이어진다. {@code effectiveFrom} 전 날짜와 되살리지 못한 값(이전 값이 비었거나
     * 형식이 다름)은 「모름」으로 두고 지어내지 않는다. 임시 휴무는 지난 날짜를 지울 수 없어 표의 날짜가 그대로 이력이다.
     */
    BusinessHoursHistory history(long shopId, LocalDate from, LocalDate to) {
        Optional<Shop> shop = shopRepository.findById(shopId);
        LocalDate effectiveFrom = shop.map(Shop::getHoursEffectiveFrom).orElse(null);
        if (effectiveFrom == null || effectiveFrom.isAfter(to)) {
            return new BusinessHoursHistory(effectiveFrom, Map.of(), Set.of());
        }
        Map<DayOfWeek, BusinessCalendar.Day> current = new EnumMap<>(DayOfWeek.class);
        for (HoursRow row : hoursRepository.findRowsByShopId(shopId)) {
            current.put(row.weekday(), new BusinessCalendar.Day(row.closed(), row.openTime(), row.closeTime(), row.breakStart(), row.breakEnd()));
        }
        Map<DayOfWeek, List<ShopChangeLog>> logs = new EnumMap<>(DayOfWeek.class);
        for (ShopChangeLog log : changeLogRepository.findByShopIdAndFieldStartingWithOrderByIdAsc(shopId, HOURS_FIELD)) {
            weekdayOf(log.getField()).ifPresent(day -> logs.computeIfAbsent(day, d -> new ArrayList<>()).add(log));
        }
        Map<LocalDate, BusinessCalendar.Day> days = new HashMap<>();
        for (LocalDate d = from.isBefore(effectiveFrom) ? effectiveFrom : from; !d.isAfter(to); d = d.plusDays(1)) {
            LocalDate date = d;
            dayOn(date, logs.getOrDefault(date.getDayOfWeek(), List.of()), current.get(date.getDayOfWeek())).ifPresent(day -> days.put(date, day));
        }
        Set<LocalDate> closures = new HashSet<>();
        closureRepository.findByShopIdAndClosureDateBetween(shopId, from, to).forEach(c -> closures.add(c.getClosureDate()));
        return new BusinessHoursHistory(effectiveFrom, Map.copyOf(days), Set.copyOf(closures));
    }

    /** 한 요일의 이력(저장 순서)으로 그날 운영시간 — 위 ①②③ */
    private static Optional<BusinessCalendar.Day> dayOn(LocalDate date, List<ShopChangeLog> logs, BusinessCalendar.Day current) {
        ShopChangeLog last = null;
        ShopChangeLog next = null;
        for (ShopChangeLog log : logs) {
            if (log.getCreatedAt() != null && !log.getCreatedAt().toLocalDate().isAfter(date)) {
                last = log;
            } else if (next == null) {
                next = log;
            }
        }
        if (last != null) {
            return parse(last.getAfterValue());
        }
        if (next != null) {
            return parse(next.getBeforeValue());
        }
        return Optional.ofNullable(current);
    }

    private static Optional<DayOfWeek> weekdayOf(String field) {
        try {
            return Optional.of(DayOfWeek.valueOf(field.substring(HOURS_FIELD.length())));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /** {@link #describe}의 반대 — 「휴무」 · 「09:00-18:00」 · 「09:00-18:00 휴게 12:00-13:00」. 비었거나 형식이 다르면 빈 값(「모름」) */
    static Optional<BusinessCalendar.Day> parse(String value) {
        if (value == null) {
            return Optional.empty();
        }
        if (CLOSED_TEXT.equals(value)) {
            return Optional.of(new BusinessCalendar.Day(true, null, null, null, null));
        }
        Matcher m = DESCRIBED.matcher(value);
        if (!m.matches()) {
            return Optional.empty();
        }
        try {
            return Optional.of(new BusinessCalendar.Day(false, LocalTime.parse(m.group(1)), LocalTime.parse(m.group(2)),
                m.group(3) == null ? null : LocalTime.parse(m.group(3)), m.group(4) == null ? null : LocalTime.parse(m.group(4))));
        } catch (java.time.format.DateTimeParseException e) {
            return Optional.empty();
        }
    }

    /**
     * 67 {@code today}: 서버가 오늘(서울) 요일·임시 휴무로 판정한다. 미설정이면 null. 휴무 종류는 {@code closedType}(임시 휴무가 정기 휴무보다
     * 먼저), 임시 휴무면 사유(없으면 null), 정기 휴무면 사유 null.
     */
    ShopTodayResponse today(long shopId) {
        Optional<BusinessCalendar> calendar = calendar(shopId);
        if (calendar.isEmpty()) {
            return null;
        }
        LocalDate date = today();
        if (calendar.get().closures().containsKey(date)) {
            return new ShopTodayResponse(date, true, ShopTodayResponse.CLOSURE, calendar.get().closures().get(date), null, null, null, null);
        }
        BusinessCalendar.Day day = calendar.get().weekdays().get(date.getDayOfWeek());
        return new ShopTodayResponse(date, day.closed(), day.closed() ? ShopTodayResponse.REGULAR : null, null, format(day.openTime()),
            format(day.closeTime()),
            format(day.breakStart()), format(day.breakEnd()));
    }

    @Override
    @Transactional
    public BusinessHoursView saveHours(long shopId, long staffId, List<WeekdayHoursInput> weekdays, Integer version) {
        List<ParsedDay> parsed = validate(weekdays, version);
        Shop shop = shopRepository.findForUpdate(shopId).orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        if (shop.getHoursVersion() != version) {
            throw new BusinessException(ErrorCode.CONCURRENT_MODIFICATION);
        }
        Map<DayOfWeek, ShopBusinessHours> existing = new EnumMap<>(DayOfWeek.class);
        hoursRepository.findByShopId(shopId).forEach(row -> existing.put(row.getWeekday(), row));
        for (ParsedDay day : parsed) {
            ShopBusinessHours row = existing.get(day.weekday());
            String before = row == null ? null : describe(row);
            if (row == null) {
                row = ShopBusinessHours.of(shopId, day.weekday());
            }
            row.change(day.closed(), day.open(), day.close(), day.breakStart(), day.breakEnd());
            hoursRepository.save(row);
            changeRecorder.byStaff(shopId, staffId, HOURS_FIELD + day.weekday().name(), before, describe(row));
        }
        shop.markHoursSaved(today());
        shop.completeProfileIfReady(true, LocalDateTime.now(clock));
        return view(shop);
    }

    @Override
    @Transactional
    public ClosureView addClosure(long shopId, long staffId, LocalDate date, String reason) {
        String trimmed = reason == null || reason.isBlank() ? null : reason.strip();
        List<FieldErrorDetail> errors = new ArrayList<>();
        if (date == null) {
            errors.add(new FieldErrorDetail("date", REQUIRED));
        } else if (date.isBefore(today())) {
            errors.add(new FieldErrorDetail("date", CLOSURE_PAST));
        } else if (date.isAfter(QueryDateRange.MAX)) {
            errors.add(new FieldErrorDetail("date", CLOSURE_RANGE));
        }
        if (trimmed != null && trimmed.length() > CLOSURE_REASON_LIMIT) {
            errors.add(new FieldErrorDetail("reason", CLOSURE_REASON_MAX));
        }
        if (!errors.isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, errors, null, null);
        }
        shopRepository.findForUpdate(shopId).orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        if (closureRepository.existsByShopIdAndClosureDate(shopId, date)) {
            throw new BusinessException(ErrorCode.CONFLICT);
        }
        closureRepository.save(ShopClosure.of(shopId, date, trimmed));
        changeRecorder.byStaff(shopId, staffId, "closure", null, describeClosure(date, trimmed));
        return new ClosureView(date, trimmed);
    }

    /**
     * API 72: 오늘 이후 임시 휴무만 지운다. 없거나 지난 날짜면 404(지난 휴무는 기록으로 남긴다 — 69에 보이지 않는 것과 같은 기준).
     */
    @Transactional
    public LocalDate deleteClosure(long shopId, long staffId, LocalDate date) {
        shopRepository.findForUpdate(shopId).orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        ShopClosure closure = closureRepository.findByShopIdAndClosureDate(shopId, date)
            .filter(c -> !c.getClosureDate().isBefore(today()))
            .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        closureRepository.delete(closure);
        changeRecorder.byStaff(shopId, staffId, "closure", describeClosure(date, closure.getReason()), null);
        return date;
    }

    // ---- 검증 (400) — 칸마다 문구 하나, FE weekdayErrors와 같은 순서 ----

    private record ParsedDay(DayOfWeek weekday, boolean closed, LocalTime open, LocalTime close, LocalTime breakStart,
                             LocalTime breakEnd) {
    }

    private static List<ParsedDay> validate(List<WeekdayHoursInput> weekdays, Integer version) {
        List<FieldErrorDetail> errors = new ArrayList<>();
        if (version == null) {
            errors.add(new FieldErrorDetail("version", REQUIRED));
        }
        if (weekdays == null || weekdays.size() != WEEK.length || !inWeekOrder(weekdays)) {
            errors.add(new FieldErrorDetail("weekdays", WEEKDAYS_REQUIRED));
            throw new BusinessException(ErrorCode.INVALID_INPUT, errors, null, null);
        }
        List<ParsedDay> parsed = new ArrayList<>();
        for (int i = 0; i < WEEK.length; i++) {
            parsed.add(validateDay(i, weekdays.get(i), errors));
        }
        if (!errors.isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, errors, null, null);
        }
        return parsed;
    }

    private static boolean inWeekOrder(List<WeekdayHoursInput> weekdays) {
        for (int i = 0; i < WEEK.length; i++) {
            WeekdayHoursInput day = weekdays.get(i);
            if (day == null || !WEEK[i].name().equals(day.weekday())) {
                return false;
            }
        }
        return true;
    }

    private static ParsedDay validateDay(int index, WeekdayHoursInput day, List<FieldErrorDetail> errors) {
        String prefix = "weekdays[" + index + "].";
        if (day.closed() == null) {
            errors.add(new FieldErrorDetail(prefix + "closed", REQUIRED));
            return null;
        }
        if (day.closed()) {
            return new ParsedDay(WEEK[index], true, null, null, null, null);
        }
        Map<String, String> dayErrors = new LinkedHashMap<>();
        LocalTime open = parse(day.openTime(), "openTime", dayErrors);
        LocalTime close = parse(day.closeTime(), "closeTime", dayErrors);
        LocalTime breakStart = parse(day.breakStart(), "breakStart", dayErrors);
        LocalTime breakEnd = parse(day.breakEnd(), "breakEnd", dayErrors);
        if (isEmpty(day.openTime())) {
            dayErrors.put("openTime", REQUIRED);
        }
        if (isEmpty(day.closeTime())) {
            dayErrors.put("closeTime", REQUIRED);
        }
        boolean hoursOk = open != null && close != null && !dayErrors.containsKey("openTime") && !dayErrors.containsKey("closeTime");
        if (hoursOk && !open.isBefore(close)) {
            dayErrors.put("closeTime", TIME_ORDER);
            hoursOk = false;
        }
        boolean hasBreak = !isEmpty(day.breakStart()) || !isEmpty(day.breakEnd());
        if (hasBreak) {
            if (isEmpty(day.breakStart())) {
                dayErrors.put("breakStart", REQUIRED);
            }
            if (isEmpty(day.breakEnd())) {
                dayErrors.put("breakEnd", REQUIRED);
            }
            if (breakStart != null && breakEnd != null && !dayErrors.containsKey("breakStart") && !dayErrors.containsKey("breakEnd")) {
                if (!breakStart.isBefore(breakEnd)) {
                    dayErrors.put("breakEnd", BREAK_ORDER);
                } else if (hoursOk && (breakStart.isBefore(open) || breakEnd.isAfter(close))) {
                    // 영업시간 자체가 틀렸으면 휴게 범위는 판정하지 않는다 — 한 칸에 오류 하나
                    dayErrors.put("breakStart", BREAK_RANGE);
                }
            }
        }
        dayErrors.forEach((key, reason) -> errors.add(new FieldErrorDetail(prefix + key, reason)));
        return new ParsedDay(WEEK[index], false, open, close, hasBreak ? breakStart : null, hasBreak ? breakEnd : null);
    }

    private static LocalTime parse(String value, String key, Map<String, String> dayErrors) {
        if (isEmpty(value)) {
            return null;
        }
        if (!HALF_HOUR_TIME.matcher(value).matches()) {
            dayErrors.put(key, HALF_HOUR);
            return null;
        }
        return LocalTime.parse(value, HH_MM);
    }

    private static boolean isEmpty(String value) {
        return value == null || value.isEmpty();
    }

    // ---- 표시 ----

    private List<ShopBusinessHours> sortedRows(long shopId) {
        List<ShopBusinessHours> rows = new ArrayList<>(hoursRepository.findByShopId(shopId));
        rows.sort(Comparator.comparing(ShopBusinessHours::getWeekday));
        return rows;
    }

    private static WeekdayHoursView toView(ShopBusinessHours row) {
        return new WeekdayHoursView(row.getWeekday().name(), row.isClosed(), format(row.getOpenTime()), format(row.getCloseTime()),
            format(row.getBreakStart()), format(row.getBreakEnd()));
    }

    static String format(LocalTime time) {
        return time == null ? null : time.format(HH_MM);
    }

    /** 이력 값: 「휴무」 또는 「09:00-18:00」, 휴게가 있으면 「09:00-18:00 휴게 12:00-13:00」 */
    private static String describe(ShopBusinessHours row) {
        if (row.isClosed()) {
            return CLOSED_TEXT;
        }
        String base = format(row.getOpenTime()) + "-" + format(row.getCloseTime());
        return row.getBreakStart() == null ? base : base + BREAK_TEXT + format(row.getBreakStart()) + "-" + format(row.getBreakEnd());
    }

    private static String describeClosure(LocalDate date, String reason) {
        return reason == null ? date.toString() : date + " " + reason;
    }

    private LocalDate today() {
        return LocalDate.now(clock);
    }
}
