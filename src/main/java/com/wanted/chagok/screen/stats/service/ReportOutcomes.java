package com.wanted.chagok.screen.stats.service;

import com.wanted.chagok.domain.contact.api.ContactRef;
import com.wanted.chagok.domain.reservation.api.ReservationStat;
import com.wanted.chagok.screen.stats.dto.ReportResponse;
import com.wanted.chagok.screen.stats.dto.ReportResponse.Recovery;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * API 58 취소·노쇼·회복 지표와 판단·행동 규칙 (P2-E2 2단계, 계약 chagok-docs#335 issuecomment-7373056467, 확정값 7372422712).
 * DB를 읽지 않는 순수 함수만 둔다 — 읽기는 {@link ReportService}가 도메인 {@code api}로 하고 여기로 넘긴다.
 * 관찰 기간(N일)은 사건 날짜 다음 날부터 N일째까지이고, N일째가 오늘보다 앞일 때만 「관찰 끝」(분모)이다. 아직이면 {@code pending}.
 */
final class ReportOutcomes {

    static final int CONTACT_DAYS = 7;
    static final int REBOOK_DAYS = 14;
    static final int VISIT_DAYS = 30;
    static final int ABSENT_FOLLOW_UP_DAYS = 7;
    static final int REPEAT_MONTHS = 12;
    static final int REPEAT_MIN = 2;
    static final int UPCOMING_DAYS = 7;
    static final long CELL_MIN_BAD = 3;
    static final double CELL_RATIO = 2.0;
    static final double LEAD_STEP = 0.10;
    static final double ASSIGNEE_SHARE = 0.60;
    static final int LIST_LIMIT = 20;
    private static final double EPS = 1e-9;
    private static final List<String> ORDER = List.of("R2", "R3", "R6", "R7", "R8", "R9", "R13", "R10");
    private static final Map<String, Integer> PRIORITY = Map.of("R2", 1, "R3", 1, "R6", 1, "R7", 2, "R8", 3, "R9", 3, "R13", 3, "R10", 4);
    private static final String[] WEEKDAY = {"월요일", "화요일", "수요일", "목요일", "금요일", "토요일", "일요일"};

    private ReportOutcomes() {
    }

    // ---- 관찰 기간 ----

    /** 사건 날짜 + days일째가 오늘보다 앞이면 관찰이 끝났다 */
    static boolean observed(LocalDate event, int days, LocalDate today) {
        return event.plusDays(days).isBefore(today);
    }

    /** 사건 날짜 다음 날 ~ days일째(양 끝 포함) */
    static boolean within(LocalDate event, LocalDate date, int days) {
        return date.isAfter(event) && !date.isAfter(event.plusDays(days));
    }

    static <T> Recovery recovery(Collection<T> items, Function<T, LocalDate> eventDate, int days, LocalDate today, Predicate<T> recovered) {
        long observed = 0;
        long count = 0;
        long pending = 0;
        for (T item : items) {
            if (observed(eventDate.apply(item), days, today)) {
                observed++;
                if (recovered.test(item)) {
                    count++;
                }
            } else {
                pending++;
            }
        }
        return new Recovery(observed, count, ReportService.rate(count, observed), pending);
    }

    // ---- #25 칸별 결과 ----

    static List<ReportResponse.OutcomeCell> outcomeCells(List<ReservationStat> reservations) {
        Map<Integer, long[]> cells = new TreeMap<>();
        for (ReservationStat r : reservations) {
            long[] c = cells.computeIfAbsent(r.reservedAt().getDayOfWeek().getValue() * 100 + r.reservedAt().getHour(), k -> new long[3]);
            c[0]++;
            if (r.canceled()) {
                c[1]++;
            } else if (r.noShow()) {
                c[2]++;
            }
        }
        return cells.entrySet().stream()
            .map(e -> new ReportResponse.OutcomeCell(DayOfWeek.of(e.getKey() / 100).name(), e.getKey() % 100, e.getValue()[0], e.getValue()[1],
                e.getValue()[2]))
            .toList();
    }

    // ---- 반복 ----

    /** 최근 12개월 안 조건에 맞는 예약이 2회 이상인 차량 */
    static Set<Long> repeatVehicles(List<ReservationStat> lastYear, Predicate<ReservationStat> kind) {
        return lastYear.stream().filter(kind)
            .collect(Collectors.groupingBy(ReservationStat::vehicleId, Collectors.counting()))
            .entrySet().stream().filter(e -> e.getValue() >= REPEAT_MIN).map(Map.Entry::getKey).collect(Collectors.toSet());
    }

    // ---- #32 첫 방문 예정 노쇼 ----

    static long firstVisitPlanned(List<ReservationStat> noShows, Map<Long, List<LocalDate>> visits) {
        return noShows.stream()
            .filter(n -> visits.getOrDefault(n.vehicleId(), List.of()).stream().noneMatch(d -> d.isBefore(n.reservedAt().toLocalDate())))
            .count();
    }

    // ---- #36 노쇼 슬롯 재사용 ----

    static long slotReused(List<ReservationStat> noShows, List<ReservationStat> all) {
        return noShows.stream()
            .filter(n -> all.stream().anyMatch(r -> r.reservationId() != n.reservationId() && "COMPLETED".equals(r.status())
                && r.assigneeId() == n.assigneeId() && r.reservedAt().equals(n.reservedAt())))
            .count();
    }

    // ---- 회복 판정 재료 ----

    /** 같은 차량에 기준 시각 뒤 등록된(등록 시각 > 기준) 취소·노쇼 아닌 예약이 days일 안에 있는가 */
    static boolean rebookedWithin(ReservationStat base, LocalDateTime since, List<ReservationStat> vehicleReservations, int days) {
        return vehicleReservations.stream().anyMatch(r -> r.reservationId() != base.reservationId() && !r.canceled() && !r.noShow()
            && r.createdAt() != null && r.createdAt().isAfter(since) && !r.createdAt().toLocalDate().isAfter(since.toLocalDate().plusDays(days)));
    }

    /** 같은 차량에 기준 시각 뒤 등록된 취소·노쇼 아닌 예약이 지금까지 하나라도 있는가(R6 — 기한 없음, 계약 정정 #335 7382125904 ①) */
    static boolean rebookedSince(ReservationStat base, LocalDateTime since, List<ReservationStat> vehicleReservations) {
        return vehicleReservations.stream().anyMatch(r -> r.reservationId() != base.reservationId() && !r.canceled() && !r.noShow()
            && r.createdAt() != null && r.createdAt().isAfter(since));
    }

    static boolean visitedWithin(LocalDate event, List<LocalDate> visits, int days) {
        return visits.stream().anyMatch(d -> within(event, d, days));
    }

    /** 그 고객의 연락 중 기준 시각 뒤 days일 안(날짜 기준)에 한 것이 있는가 */
    static boolean contactedWithin(LocalDateTime since, List<ContactRef> customerContacts, int days) {
        return customerContacts.stream().anyMatch(c -> c.contactedAt().isAfter(since)
            && !c.contactedAt().toLocalDate().isAfter(since.toLocalDate().plusDays(days)));
    }

    /** #39 기간 안 「부재」 연락 중 7일 안 같은 고객 다음 연락 */
    static Recovery absentFollowUp(List<ContactRef> inPeriod, List<ContactRef> extended, LocalDate today) {
        Map<Long, List<ContactRef>> byCustomer = extended.stream().collect(Collectors.groupingBy(ContactRef::customerId));
        List<ContactRef> absent = inPeriod.stream().filter(c -> "ABSENT".equals(c.result())).toList();
        return recovery(absent, c -> c.contactedAt().toLocalDate(), ABSENT_FOLLOW_UP_DAYS, today,
            c -> contactedWithin(c.contactedAt(), byCustomer.getOrDefault(c.customerId(), List.of()), ABSENT_FOLLOW_UP_DAYS));
    }

    /**
     * R6 재료(계약 정정 chagok-docs#335 issuecomment-7382125904 ①): 노쇼 날짜 + 14일이 지난 노쇼(차량마다 가장 최근 것) 중
     * 그 뒤 지금까지 재예약(등록)·방문·연락이 하나도 없는 차량 — 「아직 아무 후속도 없는 차량」. 연락 대상이 아닌 고객
     * ({@code excludedCustomers} — 최근 12개월 마지막 연락이 연락 거부·번호 오류)은 뺀다. 활성 고객·차량 거르기는 호출하는 쪽.
     */
    static List<ReservationStat> notRecovered(List<ReservationStat> noShows, Map<Long, List<ReservationStat>> byVehicle,
                                              Map<Long, List<LocalDate>> visits, Map<Long, Long> vehicleCustomer,
                                              Map<Long, List<ContactRef>> contactsByCustomer, Set<Long> excludedCustomers, LocalDate today) {
        Map<Long, ReservationStat> latest = new HashMap<>();
        noShows.forEach(n -> latest.merge(n.vehicleId(), n, (a, b) -> a.reservedAt().isAfter(b.reservedAt()) ? a : b));
        return latest.values().stream()
            .filter(n -> observed(n.reservedAt().toLocalDate(), REBOOK_DAYS, today))
            .filter(n -> {
                Long customer = vehicleCustomer.get(n.vehicleId());
                if (customer == null || excludedCustomers.contains(customer)) {
                    return false;
                }
                LocalDateTime at = n.reservedAt();
                boolean rebooked = rebookedSince(n, at, byVehicle.getOrDefault(n.vehicleId(), List.of()));
                boolean visited = visits.getOrDefault(n.vehicleId(), List.of()).stream().anyMatch(d -> d.isAfter(at.toLocalDate()));
                boolean contacted = contactsByCustomer.getOrDefault(customer, List.of()).stream().anyMatch(c -> c.contactedAt().isAfter(at));
                return !rebooked && !visited && !contacted;
            })
            .sorted(Comparator.comparing(ReservationStat::reservedAt).reversed())
            .toList();
    }

    /** 최근 12개월 안 고객별 마지막 연락 결과가 연락 거부·번호 오류인 고객(연락 대상 아님) */
    static Set<Long> notContactable(List<ContactRef> lastYear) {
        Map<Long, ContactRef> last = new HashMap<>();
        lastYear.forEach(c -> last.merge(c.customerId(), c, (a, b) -> a.contactedAt().isAfter(b.contactedAt()) ? a : b));
        Set<Long> result = new HashSet<>();
        last.forEach((id, c) -> {
            if ("REFUSED".equals(c.result()) || "WRONG_NUMBER".equals(c.result())) {
                result.add(id);
            }
        });
        return result;
    }

    // ---- 규칙 R6·R7·R8·R9·R13 ----

    static Optional<ReportResponse.Suggestion> r6(long notRecovered) {
        if (notRecovered == 0) {
            return Optional.empty();
        }
        return Optional.of(suggestion("R6", "노쇼 뒤 다시 예약·방문·연락이 없는 차량 " + notRecovered + "대가 있습니다.",
            Map.of("vehicles", notRecovered), "NO_SHOW_LIST", "일정 확인 연락", "다음 점검 시기까지 메모만 남기기"));
    }

    /** 오늘~7일 뒤 예약(예약·진행중) 중 반복 노쇼 차량 */
    static Optional<ReportResponse.Suggestion> r7(List<ReservationStat> upcoming, Set<Long> repeatNoShowVehicles) {
        long n = upcoming.stream().filter(ReportOutcomes::open).map(ReservationStat::vehicleId).filter(repeatNoShowVehicles::contains).distinct().count();
        if (n == 0) {
            return Optional.empty();
        }
        return Optional.of(suggestion("R7", "앞으로 7일 예약 중 최근 12개월 노쇼가 " + REPEAT_MIN + "회 이상인 차량 " + n + "대가 있습니다.",
            Map.of("vehicles", n), "UPCOMING", "예약 전날 확인 연락", "예약 메모에 안내 남기기"));
    }

    /** 취소·노쇼가 몰린 요일×시 칸 — 칸 3건 이상·칸 5건 이상·전체 비율의 2배 이상(전체 5건 이상). 가장 높은 칸 하나 */
    static Optional<ReportResponse.Suggestion> r8(List<ReportResponse.OutcomeCell> cells) {
        long total = cells.stream().mapToLong(ReportResponse.OutcomeCell::total).sum();
        long bad = cells.stream().mapToLong(c -> c.canceled() + c.noShow()).sum();
        if (total < ReportNarrator.MIN_BASE || bad == 0) {
            return Optional.empty();
        }
        double all = (double) bad / total;
        ReportResponse.OutcomeCell best = null;
        double bestRate = 0;
        for (ReportResponse.OutcomeCell c : cells) {
            long cellBad = c.canceled() + c.noShow();
            double rate = c.total() == 0 ? 0 : (double) cellBad / c.total();
            if (cellBad >= CELL_MIN_BAD && c.total() >= ReportNarrator.MIN_BASE && rate + EPS >= all * CELL_RATIO && rate > bestRate + EPS) {
                best = c;
                bestRate = rate;
            }
        }
        if (best == null) {
            return Optional.empty();
        }
        Double cellRate = ReportService.rate(best.canceled() + best.noShow(), best.total());
        Double allRate = ReportService.rate(bad, total);
        return Optional.of(suggestion("R8", weekday(best.weekday()) + " " + best.hour() + "시 예약의 취소·노쇼가 " + ReportNarrator.pct(cellRate)
                + "로 전체(" + ReportNarrator.pct(allRate) + ")보다 높습니다. 원인은 기록만으로 알 수 없습니다.",
            Map.of("weekday", best.weekday(), "hour", best.hour(), "cellRate", cellRate, "allRate", allRate), "RESERVATIONS_TAB",
            "그 시간대 예약 전 확인 연락", "운영시간 조정 검토"));
    }

    /** 직전(당일·1~2일 전) 취소 비중이 직전 기간보다 10%p 이상 커졌다 — 두 기간 취소 시각 있는 취소 5건 이상 */
    static Optional<ReportResponse.Suggestion> r9(long curWithTime, Map<String, Long> curLead, long prevWithTime, Map<String, Long> prevLead) {
        if (curWithTime < ReportNarrator.MIN_BASE || prevWithTime < ReportNarrator.MIN_BASE) {
            return Optional.empty();
        }
        Double cur = ReportService.rate(late(curLead), curWithTime);
        Double prev = ReportService.rate(late(prevLead), prevWithTime);
        if (cur - prev + EPS < LEAD_STEP) {
            return Optional.empty();
        }
        return Optional.of(suggestion("R9", "예약 직전(2일 이내) 취소 비중이 직전 기간 " + ReportNarrator.pct(prev) + "에서 "
                + ReportNarrator.pct(cur) + "로 늘었습니다.",
            Map.of("current", cur, "previous", prev), "RESERVATIONS_TAB", "2일 전 확인 연락", "빈 시간을 다른 예약으로 채우기"));
    }

    /** 오늘~7일 뒤 예약(예약·진행중) 5건 이상에서 한 담당 비중 60% 이상 — 평가가 아니라 일정 조정 참고 */
    static Optional<ReportResponse.Suggestion> r13(List<ReservationStat> upcoming, Map<Long, String> names) {
        List<ReservationStat> open = upcoming.stream().filter(ReportOutcomes::open).toList();
        if (open.size() < ReportNarrator.MIN_BASE) {
            return Optional.empty();
        }
        Map<Long, Long> byAssignee = open.stream().collect(Collectors.groupingBy(ReservationStat::assigneeId, TreeMap::new, Collectors.counting()));
        Map.Entry<Long, Long> top = byAssignee.entrySet().stream().max(Map.Entry.comparingByValue()).orElseThrow();
        Double share = ReportService.rate(top.getValue(), open.size());
        if (share + EPS < ASSIGNEE_SHARE) {
            return Optional.empty();
        }
        String name = names.getOrDefault(top.getKey(), "");
        return Optional.of(suggestion("R13", "앞으로 7일 예약의 " + ReportNarrator.pct(share) + "가 " + (name.isBlank() ? "한 담당" : name)
                + "에게 배정돼 있습니다. 업무 평가가 아니라 일정 조정 참고입니다.",
            Map.of("staffId", top.getKey(), "share", share), "WORK_TAB", "배정 다시 보기", "그대로 유지"));
    }

    // ---- P2-E2 3단계: 취소 사유 (지표 #28, 규칙 R10) ----

    /** 취소 사유 이름 → 화면 글자(문장용). 값은 reservation {@code CancelReason}과 같다 */
    static final Map<String, String> CANCEL_REASON_LABEL = new java.util.LinkedHashMap<>(Map.of());
    static {
        CANCEL_REASON_LABEL.put("CUSTOMER_SCHEDULE", "고객 일정 변경");
        CANCEL_REASON_LABEL.put("DONE_ELSEWHERE", "다른 곳에서 정비");
        CANCEL_REASON_LABEL.put("NOT_NEEDED", "정비가 필요 없어짐");
        CANCEL_REASON_LABEL.put("SHOP_SCHEDULE", "정비소 사정");
        CANCEL_REASON_LABEL.put("OTHER", "기타");
    }

    /** R10 문턱: 사유가 있는 취소 중 한 사유 비중 */
    static final double REASON_SHARE = 0.4;

    /** 기간 안 취소의 사유 구성. 사유 5개 키는 늘 있다(0 포함) */
    static ReportResponse.CancelReasons cancelReasons(List<ReservationStat> reservations) {
        Map<String, Long> byReason = new java.util.LinkedHashMap<>();
        CANCEL_REASON_LABEL.keySet().forEach(k -> byReason.put(k, 0L));
        long canceled = 0;
        long recorded = 0;
        for (ReservationStat r : reservations) {
            if (!r.canceled()) {
                continue;
            }
            canceled++;
            if (r.cancelReason() != null && byReason.containsKey(r.cancelReason())) {
                recorded++;
                byReason.merge(r.cancelReason(), 1L, Long::sum);
            }
        }
        return new ReportResponse.CancelReasons(canceled, recorded, canceled - recorded, byReason);
    }

    /** R10: 사유가 있는 취소 5건 이상에서 한 사유 비중 40% 이상(가장 많은 사유 하나, 같으면 표 순서) — 원인 판정이 아니라 직원이 고른 분류 */
    static Optional<ReportResponse.Suggestion> r10(ReportResponse.CancelReasons reasons) {
        if (reasons.recorded() < ReportNarrator.MIN_BASE) {
            return Optional.empty();
        }
        long max = reasons.byReason().values().stream().mapToLong(Long::longValue).max().orElse(0);
        List<String> tops = reasons.byReason().entrySet().stream().filter(e -> e.getValue() == max).map(Map.Entry::getKey).toList();
        String top = tops.get(0); // 같으면 사유 순서
        Double share = ReportService.rate(max, reasons.recorded());
        if (share + EPS < REASON_SHARE) {
            return Optional.empty();
        }
        // 조사가 필요 없는 꼴(「X」 사유가)로 쓰고, 같은 건수의 사유가 둘 이상이면 「가장 많은 사유 중 하나」로 쓴다 — 단정하지 않음
        String which = tops.size() > 1 ? "가장 많은 사유 중 하나입니다" : "가장 많습니다";
        return Optional.of(suggestion("R10", "사유를 고른 취소 " + reasons.recorded() + "건 중 「" + CANCEL_REASON_LABEL.get(top) + "」 사유가 "
                + ReportNarrator.pct(share) + "로 " + which + ". 사유는 직원이 고른 분류라 원인을 단정하지는 않습니다.",
            Map.of("reason", top, "share", share, "recorded", reasons.recorded()), "RESERVATIONS_TAB",
            "사유에 맞는 대응(예약 전 안내·일정 운영) 정하기", "그대로 두고 다음 기간에 다시 보기"));
    }

    /** 연락 → 예약 연결 (지표 #37·#38). linked = 연결된 예약이 하나라도 있는 연락(연락 하나에 예약 하나) */
    static ReportResponse.ContactReservations contactReservations(int reservedContacts, List<ReservationStat> linkedReservations) {
        long linked = linkedReservations.stream().map(ReservationStat::contactLogId).filter(java.util.Objects::nonNull).distinct().count();
        long visited = linkedReservations.stream().filter(r -> "COMPLETED".equals(r.status())).count();
        long pending = linkedReservations.stream().filter(ReportOutcomes::open).count();
        return new ReportResponse.ContactReservations(reservedContacts, linked, ReportService.rate(linked, reservedContacts), visited, pending);
    }

    /** 우선순위(1 → 4) → 같은 순위는 R2·R3·R6·R7·R8·R9·R13·R10 순 */
    static List<ReportResponse.Suggestion> ordered(List<ReportResponse.Suggestion> suggestions) {
        List<ReportResponse.Suggestion> result = new ArrayList<>(suggestions);
        result.sort(Comparator.comparingInt((ReportResponse.Suggestion s) -> PRIORITY.getOrDefault(s.id(), 9))
            .thenComparingInt(s -> ORDER.indexOf(s.id())));
        return result;
    }

    private static boolean open(ReservationStat r) {
        return "RESERVED".equals(r.status()) || "IN_PROGRESS".equals(r.status());
    }

    private static long late(Map<String, Long> lead) {
        return lead.getOrDefault("SAME_DAY", 0L) + lead.getOrDefault("D1_2", 0L);
    }

    private static String weekday(String name) {
        return WEEKDAY[DayOfWeek.valueOf(name).getValue() - 1];
    }

    private static ReportResponse.Suggestion suggestion(String id, String message, Map<String, Object> evidence, String link, String alt1,
                                                        String alt2) {
        Map<String, Object> e = new HashMap<>(evidence);
        e.put("alternatives", List.of(alt1, alt2));
        return new ReportResponse.Suggestion(id, message, Map.copyOf(e), link);
    }
}
