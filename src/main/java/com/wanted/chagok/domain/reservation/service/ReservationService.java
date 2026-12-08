package com.wanted.chagok.domain.reservation.service;

import com.wanted.chagok.domain.account.api.AssigneeRef;
import com.wanted.chagok.domain.account.api.StaffReader;
import com.wanted.chagok.domain.contact.api.ContactLink;
import com.wanted.chagok.domain.contact.api.ContactReader;
import com.wanted.chagok.domain.customer.api.CustomerReader;
import com.wanted.chagok.domain.customer.api.CustomerWriter;
import com.wanted.chagok.domain.customer.api.VehicleRef;
import com.wanted.chagok.domain.customer.api.VehicleSummary;
import com.wanted.chagok.domain.item.api.ItemReader;
import com.wanted.chagok.domain.item.api.ItemRef;
import com.wanted.chagok.domain.reservation.api.BusinessHoursForBooking;
import com.wanted.chagok.domain.reservation.api.CancellationSummary;
import com.wanted.chagok.domain.reservation.api.ReservationAssignee;
import com.wanted.chagok.domain.reservation.api.ReservationDay;
import com.wanted.chagok.domain.reservation.api.ReservationDetail;
import com.wanted.chagok.domain.reservation.api.ReservationReader;
import com.wanted.chagok.domain.reservation.api.ReservationRef;
import com.wanted.chagok.domain.reservation.api.ReservationSlots;
import com.wanted.chagok.domain.reservation.api.ReservationStat;
import com.wanted.chagok.domain.reservation.api.ReservationSummary;
import com.wanted.chagok.domain.reservation.dto.ReservationCorrectRequest;
import com.wanted.chagok.domain.reservation.dto.ReservationCreateRequest;
import com.wanted.chagok.domain.reservation.dto.ReservationCreateResponse;
import com.wanted.chagok.domain.reservation.dto.ReservationListResponse;
import com.wanted.chagok.domain.reservation.dto.ReservationResponse;
import com.wanted.chagok.domain.reservation.dto.ReservationRevisionListResponse;
import com.wanted.chagok.domain.reservation.dto.ReservationStartRequest;
import com.wanted.chagok.domain.reservation.dto.ReservationUpdateRequest;
import com.wanted.chagok.domain.reservation.entity.CancelReason;
import com.wanted.chagok.domain.reservation.entity.Reservation;
import com.wanted.chagok.domain.reservation.entity.ReservationItem;
import com.wanted.chagok.domain.reservation.entity.ReservationRevision;
import com.wanted.chagok.domain.reservation.entity.ReservationStatus;
import com.wanted.chagok.domain.reservation.repository.ReservationItemRepository;
import com.wanted.chagok.domain.reservation.repository.ReservationRepository;
import com.wanted.chagok.domain.reservation.repository.ReservationRevisionRepository;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.global.validation.QueryDateRange;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 예약 유스케이스. 다른 도메인 계약({@code ReservationReader})을 구현하고, 기간 조회(API 15)·등록(API 16)·
 * 방문 완료(API 18)·변경(API 19)·방문 접수(API 39)를 한다.
 * 다른 도메인은 {@code customer.api}·{@code item.api}로만 부른다 (CONVENTIONS 3장).
 */
@Service
public class ReservationService implements ReservationReader {

    /** 08 15번: 기간은 최대 42일(월 보기 6주), 시작·끝 날짜를 모두 포함해 센다. */
    static final int MAX_PERIOD_DAYS = 42;

    /** P2-B2a: 노쇼 횟수를 세는 기간(개월). 이 값은 여기 한 곳에만 둔다. */
    static final int NO_SHOW_WINDOW_MONTHS = 12;

    /** 같은 담당·같은 시작 시각을 막는 유효 예약의 상태: 예약·진행중 (08 16번, R15·R17). 취소·완료·노쇼는 막지 않는다. */
    private static final List<ReservationStatus> SLOT_BLOCKING_STATUSES =
        List.of(ReservationStatus.RESERVED, ReservationStatus.IN_PROGRESS);

    private final ReservationRepository reservationRepository;
    private final ReservationItemRepository reservationItemRepository;
    private final ReservationRevisionRepository reservationRevisionRepository;
    private final CustomerReader customerReader;
    private final CustomerWriter customerWriter;
    private final ItemReader itemReader;
    private final StaffReader staffReader;
    private final BusinessHoursForBooking businessHours;
    private final ContactReader contactReader;
    private final Clock clock;

    public ReservationService(ReservationRepository reservationRepository,
                              ReservationItemRepository reservationItemRepository,
                              ReservationRevisionRepository reservationRevisionRepository,
                              CustomerReader customerReader,
                              CustomerWriter customerWriter,
                              ItemReader itemReader,
                              StaffReader staffReader,
                              BusinessHoursForBooking businessHours,
                              ContactReader contactReader,
                              Clock clock) {
        this.contactReader = contactReader;
        this.reservationRepository = reservationRepository;
        this.reservationItemRepository = reservationItemRepository;
        this.reservationRevisionRepository = reservationRevisionRepository;
        this.customerReader = customerReader;
        this.customerWriter = customerWriter;
        this.itemReader = itemReader;
        this.staffReader = staffReader;
        this.businessHours = businessHours;
        this.clock = clock;
    }

    /**
     * 유효 예약 = {@code RESERVED} + 예약 날짜 ≥ 오늘 (D-22), 또는 {@code IN_PROGRESS}(날짜 무관, D-52). 오늘은 {@code Clock}(Asia/Seoul)으로 구한다.
     * 한 차량에 둘 이상이 나와도 예외 없이 가장 이른 것 하나만 남긴다(등록 때 막는 규칙이고 DB 제약은 없다).
     */
    @Override
    @Transactional(readOnly = true)
    public Map<Long, ReservationRef> findActiveByVehicleIds(long shopId, Collection<Long> vehicleIds) {
        if (vehicleIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, ReservationRef> active = new LinkedHashMap<>();
        // 이른 순서로 오므로 차량마다 처음 만난 것이 가장 이른 예약이다
        for (Reservation r : activeCandidates(shopId, vehicleIds)) {
            active.putIfAbsent(r.getVehicleId(), new ReservationRef(r.getId(), r.getVehicleId(), r.getReservedAt()));
        }
        return active;
    }

    @Override
    @Transactional(readOnly = true)
    public List<ReservationStat> findStatsInPeriod(long shopId, LocalDateTime from, LocalDateTime toExclusive) {
        return reservationRepository.findInPeriod(shopId, from, toExclusive).stream().map(ReservationService::toStat).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<ReservationStat> findStatsByContactLogIds(long shopId, Collection<Long> contactLogIds) {
        if (contactLogIds == null || contactLogIds.isEmpty()) {
            return List.of();
        }
        return reservationRepository.findByShopIdAndContactLogIdIn(shopId, contactLogIds).stream().map(ReservationService::toStat).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<ReservationStat> findStatsByVehicleIds(long shopId, Collection<Long> vehicleIds) {
        if (vehicleIds == null || vehicleIds.isEmpty()) {
            return List.of();
        }
        return reservationRepository.findAllByVehicles(shopId, vehicleIds).stream().map(ReservationService::toStat).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<ReservationStat> findNeedsAction(long shopId) {
        // 근거: Reservation.needsAction(now)와 같은 조건(D-23) — RESERVED이고 예약 시각 < 지금. 쿼리로 거르려고 옮겨 적었다
        // LIMIT: 날짜 하한 없이 지난 RESERVED 전부(처리하지 않은 예약이 수십 건 이하라는 가정, 넘으면 기간 하한을 둔다)
        return reservationRepository.findNeedsAction(shopId, LocalDateTime.now(clock)).stream().map(ReservationService::toStat).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, ReservationStat> findCanceledNotRebooked(long shopId, Collection<ReservationStat> canceled,
                                                             Map<Long, List<LocalDate>> visitDates) {
        Set<Long> vehicleIds = canceled.stream().filter(ReservationStat::canceled).map(ReservationStat::vehicleId)
            .collect(java.util.stream.Collectors.toSet());
        if (vehicleIds.isEmpty()) {
            return Map.of();
        }
        return CanceledFollowUp.notRebooked(canceled, findStatsByVehicleIds(shopId, vehicleIds), visitDates);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, ReservationStat> findNoShowNotRebooked(long shopId, Collection<ReservationStat> noShows,
                                                           Map<Long, List<LocalDate>> visitDates) {
        Set<Long> vehicleIds = noShows.stream().filter(ReservationStat::noShow).map(ReservationStat::vehicleId)
            .collect(java.util.stream.Collectors.toSet());
        if (vehicleIds.isEmpty()) {
            return Map.of();
        }
        return CanceledFollowUp.notRebooked(ReservationStat::noShow, noShows, findStatsByVehicleIds(shopId, vehicleIds), visitDates);
    }

    @Override
    @Transactional(readOnly = true)
    public CancellationSummary summarizeCancellations(long shopId, Collection<ReservationStat> canceled) {
        // 취소 시각이 있는 취소의 차량만 읽는다(시각 없는 취소는 재예약 판정에 쓰지 않는다)
        Set<Long> vehicleIds = canceled.stream().filter(r -> r.canceled() && r.canceledAt() != null).map(ReservationStat::vehicleId)
            .collect(java.util.stream.Collectors.toSet());
        return CancellationStats.summarize(canceled, findStatsByVehicleIds(shopId, vehicleIds));
    }

    @Override
    @Transactional(readOnly = true)
    public Set<Long> findKeysBookedSince(long shopId, Map<Long, LocalDateTime> contactedAtByKey, Map<Long, List<Long>> vehiclesByKey) {
        Set<Long> vehicleIds = new java.util.HashSet<>();
        vehiclesByKey.values().forEach(vehicleIds::addAll);
        if (vehicleIds.isEmpty()) {
            return Set.of();
        }
        Set<Long> active = findActiveByVehicleIds(shopId, vehicleIds).keySet();
        Map<Long, List<ReservationStat>> byVehicle = findStatsByVehicleIds(shopId, vehicleIds).stream()
            .collect(java.util.stream.Collectors.groupingBy(ReservationStat::vehicleId));
        Set<Long> booked = new java.util.HashSet<>();
        vehiclesByKey.forEach((key, vehicles) -> {
            LocalDateTime contactedAt = contactedAtByKey.get(key);
            boolean any = vehicles.stream().anyMatch(v -> active.contains(v)
                || byVehicle.getOrDefault(v, List.of()).stream().anyMatch(r -> contactedAt != null && r.createdAt().isAfter(contactedAt)));
            if (any) {
                booked.add(key);
            }
        });
        return booked;
    }

    private static ReservationStat toStat(Reservation r) {
        return new ReservationStat(r.getId(), r.getVehicleId(), r.getReservedAt(), r.getStatus().name(), r.getAssigneeStaffId(),
            r.getCreatedAt(), r.getCanceledAt(), r.getCancelReason() == null ? null : r.getCancelReason().name(), r.getContactLogId(), r.getSlotCount());
    }

    /** 담당 정비사의 유효 예약 중 가장 이른 것(API 50 K10). 유효 예약의 정의는 {@link #activeCandidates}와 같다. */
    @Override
    @Transactional(readOnly = true)
    public Optional<ReservationRef> findEarliestActiveByAssignee(long shopId, long assigneeId) {
        Optional<Reservation> reserved = reservationRepository
            .findFirstByShopIdAndAssigneeStaffIdAndStatusAndReservedAtGreaterThanEqualOrderByReservedAtAscIdAsc(
                shopId, assigneeId, ReservationStatus.RESERVED, LocalDate.now(clock).atStartOfDay());
        Optional<Reservation> inProgress = reservationRepository
            .findFirstByShopIdAndAssigneeStaffIdAndStatusOrderByReservedAtAscIdAsc(shopId, assigneeId, ReservationStatus.IN_PROGRESS);
        return Stream.of(reserved, inProgress)
            .flatMap(Optional::stream)
            .min(Comparator.comparing(Reservation::getReservedAt).thenComparing(Reservation::getId))
            .map(r -> new ReservationRef(r.getId(), r.getVehicleId(), r.getReservedAt()));
    }

    @Override
    @Transactional(readOnly = true)
    public boolean existsAnyReservation(long shopId, Collection<Long> vehicleIds) {
        return !vehicleIds.isEmpty() && reservationRepository.existsByShopIdAndVehicleIdIn(shopId, vehicleIds);
    }

    @Override
    @Transactional(readOnly = true)
    public int countRecentNoShows(long shopId, Collection<Long> vehicleIds) {
        if (vehicleIds.isEmpty()) {
            return 0;
        }
        LocalDateTime from = LocalDate.now(clock).minusMonths(NO_SHOW_WINDOW_MONTHS).atStartOfDay();
        return Math.toIntExact(reservationRepository.countByShopIdAndVehicleIdInAndStatusAndReservedAtGreaterThanEqual(
            shopId, vehicleIds, ReservationStatus.NO_SHOW, from));
    }

    /**
     * 홈의 오늘 예약(API 04)용 하루치 조회. 목록은 15번(기간 조회)의 조립을 그대로 쓴다(같은 모양, 같은 N+1 방지).
     * 목록은 취소를 포함하고, 건수만 취소를 뺀다(D-63 B05). 방문 완료는 건수에 포함한다.
     */
    // LIMIT: 정비소·하루 예약 수십 건 이하 가정(08 15번과 같다, 쪽 나누기 없음) / 넘으면 쪽 나누기를 다시 정한다
    @Override
    @Transactional(readOnly = true)
    public ReservationDay findByDate(long shopId, LocalDate date) {
        var items = list(shopId, date, date).items();
        List<ReservationSummary> reservations = items.stream()
            .map(i -> new ReservationSummary(i.reservationId(), i.reservedAt(), i.slotCount(), i.status().name(), i.needsAction(),
                i.version(), i.vehicleId(), i.plateNumber(), i.customerId(), i.customerName(), i.phone(),
                i.purposeSummary(), i.assignee()))
            .toList();
        int active = (int) reservations.stream().filter(r -> !ReservationStatus.CANCELED.name().equals(r.status())).count();
        return new ReservationDay(active, reservations);
    }

    /** 예약 상세 패널(API 17)용 한 건 조회. 소속 확인은 {@link #getOwned} 한 곳, "처리 필요"는 Entity가 판정한다(D-23). */
    @Override
    @Transactional(readOnly = true)
    public ReservationDetail getOwnedDetail(long shopId, long reservationId) {
        Reservation r = getOwned(shopId, reservationId);
        List<Long> itemIds = reservationItemRepository.findByShopIdAndReservationIdIn(shopId, List.of(r.getId())).stream()
            .map(ReservationItem::getServiceItemId)
            .toList();
        ReservationAssignee assignee = assigneeOf(assigneesByStaffId(shopId), r);
        return new ReservationDetail(r.getId(), r.getVehicleId(), r.getReservedAt(), r.getStatus().name(),
            r.needsAction(LocalDateTime.now(clock)), r.getVersion(), itemIds, r.isPurposeOther(), r.getPurposeMemo(), assignee, r.getSlotCount());
    }

    /**
     * 유효 예약 판정의 한 곳 (D-22·D-52): {@code RESERVED} + 예약 날짜 ≥ 오늘, 또는 {@code IN_PROGRESS}(날짜 무관). 이른 순.
     * 조회(14)·등록(16)·변경(19)이 같이 쓴다. 어제 날짜의 진행중 예약도 유효 예약이다(R23).
     * 두 쿼리({@code findByVehiclesAndStatusFrom}·{@code findByVehiclesAndStatus})는 모두 {@code shopId} 조건이 있고
     * {@code reservedAt, id} 순이라, 합쳐도 같은 순서 기준을 지킨다.
     */
    private List<Reservation> activeCandidates(long shopId, Collection<Long> vehicleIds) {
        List<Reservation> reserved = reservationRepository.findByVehiclesAndStatusFrom(
            shopId, vehicleIds, ReservationStatus.RESERVED, LocalDate.now(clock).atStartOfDay());
        List<Reservation> inProgress = reservationRepository.findByVehiclesAndStatus(
            shopId, vehicleIds, ReservationStatus.IN_PROGRESS);
        if (inProgress.isEmpty()) {
            return reserved;
        }
        List<Reservation> merged = new ArrayList<>(reserved);
        merged.addAll(inProgress);
        merged.sort(Comparator.comparing(Reservation::getReservedAt).thenComparing(Reservation::getId));
        return merged;
    }

    /**
     * API 15 기간 조회 (04 F-RSV-02, X7). 취소·노쇼 포함, 시각 순, 쪽 나누기 없음. 차량·고객 요약과 예약 목적 항목
     * 이름은 각각 한 번에 가져온다(N+1 방지). 정비소는 토큰의 값만 쓴다.
     */
    @Transactional(readOnly = true)
    public ReservationListResponse list(long shopId, LocalDate from, LocalDate to) {
        return list(shopId, from, to, null);
    }

    /**
     * API 15 기간 조회. {@code assigneeId}가 있으면 그 담당의 예약만("내 담당만" 보기, P0-나머지). 화면 필터일 뿐이라
     * 정비소 조건은 그대로이고, 없는·다른 정비소의 담당 id는 오류가 아니라 빈 목록이다 (08 15번).
     */
    @Transactional(readOnly = true)
    public ReservationListResponse list(long shopId, LocalDate from, LocalDate to, Long assigneeId) {
        validatePeriod(from, to);
        List<Reservation> reservations = assigneeId == null
            ? reservationRepository.findInPeriod(shopId, from.atStartOfDay(), to.plusDays(1).atStartOfDay())
            : reservationRepository.findInPeriodByAssignee(shopId, assigneeId, from.atStartOfDay(), to.plusDays(1).atStartOfDay());
        if (reservations.isEmpty()) {
            return new ReservationListResponse(from, to, List.of());
        }

        List<Long> reservationIds = reservations.stream().map(Reservation::getId).toList();
        Set<Long> vehicleIds = reservations.stream().map(Reservation::getVehicleId).collect(Collectors.toSet());
        Map<Long, VehicleSummary> summaries = customerReader.findVehicleSummaries(shopId, vehicleIds);

        Map<Long, List<ReservationItem>> chosenByReservation = reservationItemRepository
            .findByShopIdAndReservationIdIn(shopId, reservationIds).stream()
            .collect(Collectors.groupingBy(ReservationItem::getReservationId));
        Set<Long> itemIds = chosenByReservation.values().stream().flatMap(List::stream)
            .map(ReservationItem::getServiceItemId).collect(Collectors.toSet());
        Map<Long, ItemRef> itemRefs = itemReader.findItems(shopId, itemIds);

        LocalDateTime now = LocalDateTime.now(clock);
        Map<Long, ReservationAssignee> assignees = assigneesByStaffId(shopId);
        List<ReservationListResponse.Item> items = new ArrayList<>();
        for (Reservation r : reservations) {
            VehicleSummary vehicle = summaries.get(r.getVehicleId());
            if (vehicle == null) {
                // 예약의 차량은 복합 FK로 같은 정비소 차량임이 보장된다. 없으면 서버 버그이므로 500으로 드러낸다
                throw new IllegalStateException("예약 " + r.getId() + "의 차량 " + r.getVehicleId() + " 요약이 없다");
            }
            items.add(new ReservationListResponse.Item(
                r.getId(), r.getReservedAt(), r.getStatus(), r.needsAction(now), r.getVersion(),
                r.getVehicleId(), vehicle.plateNumber(), vehicle.customerId(), vehicle.customerName(),
                customerReader.maskPhone(vehicle.phone()),
                purposeSummary(r, chosenByReservation.getOrDefault(r.getId(), List.of()), itemRefs),
                assigneeOf(assignees, r), r.getSlotCount()));
        }
        return new ReservationListResponse(from, to, items);
    }

    /**
     * API 16 예약 등록 (04 F-RSV-01, R1~R4·R15~R20·X4·X8·X11·X13). 08 16번의 순서: 차량 소유(404) → 입력 검증(30분 단위·항목·
     * 담당, 400) → 날짜 ≥ 오늘(400) → 운영시간(400 OUTSIDE_BUSINESS_HOURS, P2-E1) → 같은 차량 유효 예약 1건(409) → 같은 담당·시간이 겹치는 유효 예약(D-21 개정, 409
     * {@code MECHANIC_SLOT_CONFLICT}) → 저장. 예약 행과 예약 목적 행은 한 트랜잭션이다.
     * P0-나머지부터 담당은 요청의 {@code assigneeId}이고 등록한 계정({@code staffId})은 등록자로만 남는다(D-51).
     *
     * <p>동시 요청(D-88, 04 R30·R31): 차량 소유 확인을 차량 행 잠금 읽기로 하고, 담당 검증 뒤 담당·등록자 직원 행을 id 순으로 잠근다
     * (항상 차량 → 정비소(공유, P2-E1 운영시간) → 직원 순서. 등록자도 잠그는 이유는 {@link #lockStaffRows}). 같은 차량·같은 담당의 요청은 줄을 서고, 늦게 온 요청은 앞 요청이 커밋한 예약을 보고 409가 된다.
     * 커밋된 예약을 보려면 잠금 뒤의 검사 조회가 최신 커밋을 읽어야 해서 이 트랜잭션은 READ COMMITTED다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ReservationCreateResponse create(long shopId, long staffId, ReservationCreateRequest request) {
        long vehicleId = request.vehicleId();
        VehicleRef vehicle = customerWriter.getOwnedVehicleForVisit(shopId, vehicleId);
        if (request.contactLogId() != null) {
            requireLinkableContact(shopId, vehicle.customerId(), request.contactLogId());
        }

        LocalDateTime reservedAt = request.reservedAt();
        requireHalfHour(reservedAt);
        // D-21 개정: 소요 칸 — 빼거나 null이면 1칸. 범위·24:00은 30분 단위 다음, 항목 앞(08 16 순서)
        int slotCount = request.slotCount() == null ? ReservationSlots.DEFAULT_COUNT : request.slotCount();
        requireValidSlotCount(reservedAt, slotCount);
        List<Long> itemIds = purposeItemIds(request.purpose());
        requireValidItems(shopId, itemIds);
        ReservationAssignee assignee = requireAssignee(shopId, request.assigneeId());
        long assigneeId = assignee.staffId();
        requireNotPastDate(reservedAt);
        // P2-E1: 형식 검사 뒤·409 검사 전. 차량 행은 위에서 이미 잠갔으므로 순서는 차량 → 정비소(공유) → 직원
        // 운영시간 미설정이어도 잠금을 건너뛰지 않는다(dyk816 #252 사후 리뷰 ② 검토, #232 계획 승인): 0.6 5번은 사장만 막아 사장이 70으로 처음
        // 저장하는 동안에도 정비사는 16을 부른다. 건너뛰면 「16이 미설정으로 판정 → 70 저장·conflicts 계산·커밋 → 16 커밋」 순서에서
        // 운영시간에 걸린 예약이 70 conflicts에도 없이 생긴다. 공유 잠금 비용은 shop 행을 쓰는 요청(68·70·71·72, 관리자 정지·수정 등)과 겹칠 때만 든다
        businessHours.lockForBooking(shopId);
        requireWithinBusinessHours(shopId, reservedAt, slotCount);
        lockStaffRows(shopId, assigneeId, staffId);
        requireActiveAssigneeLocked(shopId, assigneeId);
        requireNoActiveReservation(shopId, vehicleId, null);
        requireNoSlotConflict(shopId, assigneeId, reservedAt, slotCount, null);

        ReservationCreateRequest.Purpose purpose = request.purpose();
        boolean other = purpose != null && Boolean.TRUE.equals(purpose.other());
        String memo = purpose == null ? null : purpose.memo();
        Reservation created = Reservation.register(shopId, vehicleId, reservedAt, slotCount, other, memo, assigneeId, staffId);
        if (request.contactLogId() != null) {
            created.linkContact(request.contactLogId());
        }
        Reservation saved = reservationRepository.save(created);
        if (!itemIds.isEmpty()) {
            reservationItemRepository.saveAll(
                itemIds.stream().map(itemId -> ReservationItem.of(shopId, saved.getId(), itemId)).toList());
        }
        return ReservationCreateResponse.of(saved, assignee);
    }

    /**
     * 연락 → 예약 연결 확인 (P2-E2 3단계, API 16 {@code contactLogId}). 그 정비소의 기록(아니면 없는 것으로 봄, 격리) → 이 차량 고객의 기록 →
     * 결과가 「예약함」 → 아직 다른 예약과 연결되지 않음. 어긋나면 400 {@code field contactLogId}.
     */
    private void requireLinkableContact(long shopId, long customerId, long contactLogId) {
        // 근거: 같은 연락 = 같은 고객이라 getOwnedVehicleForVisit의 고객 행 잠금(PESSIMISTIC_WRITE)으로 같은 연락의 동시 연결이 줄을 선다
        //       → 뒤 요청은 앞 요청의 커밋을 보고 아래 「이미 연결됨」 400이 된다(UNIQUE uk_reservation_contact_log_id는 마지막 방어선)
        ContactLink contact = contactReader.findOwnedContact(shopId, contactLogId)
            .orElseThrow(() -> BusinessException.invalidField("contactLogId", "연락 기록을 찾을 수 없습니다."));
        if (contact.customerId() != customerId) {
            throw BusinessException.invalidField("contactLogId", "이 차량 고객의 연락 기록이 아닙니다.");
        }
        if (!"RESERVED".equals(contact.result())) {
            throw BusinessException.invalidField("contactLogId", "「예약함」 연락 기록만 연결할 수 있습니다.");
        }
        if (reservationRepository.existsByShopIdAndContactLogId(shopId, contactLogId)) {
            throw BusinessException.invalidField("contactLogId", "이미 다른 예약과 연결된 연락 기록입니다.");
        }
    }

    /**
     * API 18 방문 완료 (04 F-RSV-04, R5·R10·R12·R13). 순서: 정비소 소유(404) → 상태(409 INVALID_STATUS_TRANSITION) →
     * 요청 version 비교(409 CONCURRENT_MODIFICATION) → 전이 → {@code @Version} 조건 저장. 하나라도 어긋나면
     * 예외가 나고 트랜잭션이 되돌려져 상태·{@code version}이 그대로다.
     */
    @Transactional
    public ReservationResponse complete(long shopId, long reservationId, int expectedVersion) {
        Reservation reservation = getOwned(shopId, reservationId);
        reservation.complete(expectedVersion);
        // 읽은 뒤 저장 사이에 다른 요청이 먼저 바꿨으면 여기서 충돌이 드러나 409가 된다. flush 뒤에야 version이 올라간다
        reservationRepository.saveAndFlush(reservation);
        return ReservationResponse.statusChanged(reservation);
    }

    /**
     * API 39 방문 접수 (04 F-RSV-09, R21·X14). 순서(08 18·20과 같은 공통 순서): 정비소 소유(404) → 상태 {@code RESERVED}(409
     * INVALID_STATUS_TRANSITION) → 요청 version 비교(409 CONCURRENT_MODIFICATION) → 차량 연식·주행거리(비어 있으면 필수, 400) →
     * 전이 → 저장. 차량 행은 접수 때 연식·주행거리를 반영하므로 잠가서 읽는다(12번과 같은 방식). 하나라도 어긋나면 예외가 나고
     * 트랜잭션이 되돌려져 예약 상태·{@code version}·차량 값이 그대로다. 접수 뒤 정비 기록은 별도 저장이다(05 POL-95).
     */
    @Transactional
    public ReservationResponse start(long shopId, long reservationId, ReservationStartRequest request) {
        Reservation reservation = getOwned(shopId, reservationId);
        reservation.assertChangeable(request.version());

        VehicleRef vehicle = customerWriter.getOwnedVehicleForVisit(shopId, reservation.getVehicleId());
        CustomerWriter.requireVehicleInfo(vehicle, request.modelYear(), request.mileage(), "modelYear");
        // 범위 검증과 "비어 있을 때만 채움·더 클 때만 갱신" 규칙은 customer 한 곳에 있다 (D-58)
        customerWriter.applyVisit(shopId, reservation.getVehicleId(), request.modelYear(), request.mileage(), "modelYear");

        reservation.start(request.version());
        reservationRepository.saveAndFlush(reservation);
        return ReservationResponse.statusChanged(reservation);
    }

    /**
     * API 20 취소 (04 F-RSV-07, R10·R12·R13, X12). 순서는 18과 같다: 정비소 소유(404) → 상태 → {@code version} → 전이 →
     * {@code @Version} 조건 저장. 하나라도 어긋나면 예외가 나고 트랜잭션이 되돌려져 상태·{@code version}이 그대로다.
     */
    @Transactional
    public ReservationResponse cancel(long shopId, long reservationId, int expectedVersion) {
        return cancel(shopId, reservationId, expectedVersion, null);
    }

    /**
     * API 20 취소 + 선택 취소 사유(P2-E2 3단계). 사유 형식(400 {@code cancelReason})은 소유 확인보다 먼저다(바꿀 값 형식 → 소유 → 상태 → version).
     */
    @Transactional
    public ReservationResponse cancel(long shopId, long reservationId, int expectedVersion, String cancelReason) {
        CancelReason reason = null;
        if (cancelReason != null && !cancelReason.isEmpty()) {
            reason = CancelReason.parse(cancelReason);
            if (reason == null) {
                throw BusinessException.invalidField("cancelReason", "허용하지 않는 값입니다.");
            }
        }
        Reservation reservation = getOwned(shopId, reservationId);
        reservation.cancel(expectedVersion, LocalDateTime.now(clock), reason);
        reservationRepository.saveAndFlush(reservation);
        return ReservationResponse.statusChanged(reservation);
    }

    /**
     * API 21 노쇼 (04 F-RSV-08, R6·R10·R12·R13, X12). 18과 같은 순서에 시각 확인이 {@code version} 비교 다음에 붙는다
     * ({@code markNoShow(now)}, 시각은 {@code Clock}).
     */
    @Transactional
    public ReservationResponse markNoShow(long shopId, long reservationId, int expectedVersion) {
        Reservation reservation = getOwned(shopId, reservationId);
        reservation.markNoShow(expectedVersion, LocalDateTime.now(clock));
        reservationRepository.saveAndFlush(reservation);
        return ReservationResponse.statusChanged(reservation);
    }

    /**
     * API 19 예약 변경 (04 F-RSV-06, R7·R8·R9·R11·R14·R18·R24). 보낸 필드만 바꾼다. 순서(08 19번): 바꿀 필드 없음(400, 소유 확인보다
     * 먼저) → 정비소 소유(404) → 상태 {@code RESERVED}(409, 진행중도 여기서 409) → {@code version} 일치(409) → 30분 단위(400) →
     * 항목(400) → 담당 {@code assigneeId}(400, X13) → 날짜(400) → 담당 재배정 마감·사유({@link AssigneeChangePolicy}, 409·400) →
     * 같은 차량 유효 예약 1건(자기 자신 제외, 409) → 담당 중복(새 담당·새 시각, 자기 자신 제외, 409) → 변경.
     * 하나라도 어긋나면 아무것도 바꾸지 않는다.
     *
     * <p>비활성·익명화 고객 또는 비활성 차량의 예약은 무엇을 바꾸든 409 {@code INVALID_STATUS_TRANSITION}이다(08 8.5).
     * 날짜 규칙과 같은 차량 유효 예약 확인은 <b>일시({@code reservedAt})를 보낼 때만</b> 한다(08 19번). 예약 목적·메모만 바꿀 때는
     * 유효 예약이 늘지 않으므로 하지 않아, 지난 날짜 예약의 메모도 다른 예약 때문에 막히지 않는다. 담당 중복은 일시를 바꾸거나 담당을
     * 바꿀 때만 본다. 예약 목적 항목은 지운 뒤 다시 넣고, 그 항목만 바뀌어도 {@code version}이 오르도록 {@code Reservation.change}가
     * 수정 시각을 갱신한다(R11). 일시·메모와 함께 바뀌어도 {@code version}은 한 번만 오른다({@code @Version}, flush의 UPDATE).
     *
     * <p>재배정은 예약 날짜 전날까지(사장·정비사), 당일은 사장만·사유 필수, 지난 날짜는 불가다. 마감 기준은 변경 전 예약 날짜다.
     * 담당이 지금과 같으면 바꾸는 것이 아니라서 마감 판정도 이력도 남기지 않고, 그 밖에 바뀐 것이 없으면 400이다(R14).
     * 재배정은 {@code reservation_revision}에 같은 트랜잭션으로 남긴다(조회는 API 41).
     *
     * <p>동시 요청(D-88, 04 R32): 일시를 바꾸면 같은 차량 유효 예약 검사 전에 차량 행을, 일시·담당이 바뀌면 담당 중복 검사 전에 담당
     * 직원 행을 잠근다(등록과 같은 차량 → 담당 순서). 등록(16)과 같은 이유로 READ COMMITTED다.
     * 일시가 바뀌면(P2-E1) 날짜 400 뒤·재배정 마감 앞에서 운영시간 400을 보고, 차량 행 잠금 뒤 정비소를 공유 잠금하고 한 번 더 본다(차량 → 정비소 → 직원).
     * 직원 행을 잠그는 모든 변경(담당만 변경·같은 일시 재전송 포함)은 직원 잠금 전에 정비소를 공유 잠금한다(chagok-backend#312 DL-1).
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ReservationResponse update(LoginStaff staff, long reservationId, ReservationUpdateRequest request) {
        if (!request.hasChange()) {
            throw BusinessException.invalidField("reservedAt", "바꿀 항목을 하나 이상 보내 주세요.");
        }
        long shopId = staff.shopId();
        Reservation reservation = getOwned(shopId, reservationId);
        reservation.assertChangeable(request.version());

        // 검증 순서는 등록(16)과 같다: 30분 단위 → 소요 칸 → 항목 → 담당 → 날짜
        LocalDateTime reservedAt = request.reservedAt();
        if (reservedAt != null) {
            requireHalfHour(reservedAt);
        }
        // D-21 개정: 소요 칸 — null이면 그대로. 바꾼 뒤의 시작·칸 수로 범위·24:00을 본다(일시만 바꿔도 지금 칸 수로 24:00 확인)
        int currentCount = reservation.getSlotCount();
        int nextCount = request.slotCount() == null ? currentCount : request.slotCount();
        LocalDateTime nextAt = reservedAt != null ? reservedAt : reservation.getReservedAt();
        if (request.slotCount() != null || reservedAt != null) {
            requireValidSlotCount(nextAt, nextCount);
        }
        boolean countChanged = nextCount != currentCount;
        ReservationCreateRequest.Purpose purpose = request.purpose();
        List<Long> itemIds = purpose == null || purpose.itemIds() == null ? null : purposeItemIds(purpose);
        if (itemIds != null) {
            requireValidItems(shopId, itemIds);
        }
        Long newAssignee = null;
        // 지금 담당과 같으면 재배정이 아니다(08 19). 마감 판정·이력 없이 넘기고, 다른 바뀐 것이 없으면 아래에서 400이다.
        // 같은지를 먼저 본다: requireAssignee는 활성 후보에서만 찾아, 담당이 비활성이 된 예약에 같은 값을 보내면 400이 났다(#276).
        // 현재 담당은 복합 FK로 이 정비소 직원이 보장된다(07). Long은 equals로 비교한다
        if (request.assigneeId() != null && !request.assigneeId().equals(reservation.getAssigneeStaffId())) {
            newAssignee = requireAssignee(shopId, request.assigneeId()).staffId();
        }
        if (newAssignee == null && !countChanged && !request.hasChangeExceptAssigneeAndSlot()) {
            // 지금과 같은 담당·같은 칸 수만 보냄 — 바꾸는 것이 없다(R14). 담당을 보냈으면 그 필드, 아니면 slotCount(D-21 개정)
            throw request.assigneeId() != null
                ? BusinessException.invalidField("assigneeId", "바뀐 항목이 없습니다. 지금 담당과 같습니다.")
                : BusinessException.invalidField("slotCount", "바뀐 항목이 없습니다. 지금 소요 시간과 같습니다.");
        }
        if (reservedAt != null) {
            requireNotPastDate(reservedAt);
        }
        // P2-E1: 일시가 바뀔 때만 운영시간을 본다 — 담당·메모만 고치는 변경은 걸린 예약을 정리할 수 있어야 하므로 막지 않는다(계약 기본값 2)
        // D-21 개정: 칸 수가 바뀌어도 끝 시각이 바뀌므로 본다. 판정은 바뀐 뒤의 시작·칸 수로 칸마다
        boolean hoursCheck = (reservedAt != null && !reservedAt.equals(reservation.getReservedAt())) || countChanged;
        if (hoursCheck) {
            requireWithinBusinessHours(shopId, nextAt, nextCount);
        }
        if (newAssignee != null) {
            // 근거: 08 19번·R24 — 마감 기준은 변경 전 예약 날짜(일시를 같이 보내도 바뀌기 전 날짜)
            AssigneeChangePolicy.requireAllowed(staff.isOwner(), LocalDate.now(clock),
                reservation.getReservedAt().toLocalDate(), request.reassignReason());
        }
        // 일시만이 아니라 어떤 변경이든 비활성·익명화 고객·차량이면 409다(08 8.5, 04 F-CUS-10 K16). 차량 → 고객 잠금 순서도 이 호출이 지킨다
        customerWriter.getOwnedVehicleForVisit(shopId, reservation.getVehicleId());
        boolean locksStaff = reservedAt != null || countChanged || newAssignee != null;
        if (locksStaff) { // hoursCheck면 locksStaff도 참이다(일시·칸 수 변경)
            // 직원 행을 잠그기 전에는 운영시간을 보지 않는 변경(담당만 바꿈)이어도 정비소를 공유 잠금한다 — 등록(16)과 같은 차량 → 고객 → 정비소 → 직원 순서.
            // 건너뛰면 「19: 직원 X를 쥔 채 이력 INSERT의 정비소 FK S 대기 · 16: 정비소 S를 쥔 채 같은 직원 X 대기 · 70: 정비소 X 대기」가
            // 서로를 기다려 교착(1213 → 500)이 난다(chagok-backend#312 DL-1, ReservationReassignLockOrderDbTest)
            businessHours.lockForBooking(shopId);
        }
        if (hoursCheck) {
            // 정비소 공유 잠금 뒤 다시 본다. 위 검사와 이 사이에 70·71이 커밋했을 때만 결과가 다르다
            requireWithinBusinessHours(shopId, nextAt, nextCount);
        }
        // 담당 활성 확인은 assigneeId를 보내 재배정할 때만 한다(08 8.1 50 「막지 않는다」, chagok-docs#216 PM 답).
        // 일시·목적만 바꾸는 변경은 담당이 비활성이어도 막지 않는다 — 비활성 정비사가 담당인 지난 예약은 사장이 재배정으로 정리한다.
        if (locksStaff) {
            long target = newAssignee != null ? newAssignee : reservation.getAssigneeStaffId();
            // 재배정이면 이력 행(changed_by_staff_id FK)이 요청한 직원 행도 건드리므로 함께 잠근다
            if (newAssignee != null) {
                lockStaffRows(shopId, target, staff.staffId());
                requireActiveAssigneeLocked(shopId, target);
            } else {
                // 일시만 바꾸는 변경: 행은 같은 순서로 잠그되 활성 확인은 하지 않는다(담당이 비활성이어도 200)
                lockStaffRows(shopId, target, target);
            }
        }
        if (reservedAt != null) {
            // 근거: 08 19번 — 유효 예약이 둘이 되는 길은 일시를 바꿔 지난 예약을 오늘 이후로 옮기는 것뿐이다.
            // 메모·항목만 바꾸면 유효 여부가 그대로라 검사하지 않는다(지난 예약의 메모가 다른 예약 때문에 막히지 않게).
            requireNoActiveReservation(shopId, reservation.getVehicleId(), reservation.getId());
        }
        if (reservedAt != null || countChanged || newAssignee != null) {
            // 근거: 08 19번·R18·R36 — 일시·칸 수·담당이 바뀌어 같은 담당의 유효 예약과 시간이 겹치면 409(자기 자신 제외).
            // 메모·항목만 바꿀 때는 담당·시각·칸 수가 그대로라 보지 않는다
            requireNoSlotConflict(shopId, newAssignee != null ? newAssignee : reservation.getAssigneeStaffId(),
                nextAt, nextCount, reservation.getId());
        }

        long prevAssignee = reservation.getAssigneeStaffId();
        reservation.change(LocalDateTime.now(clock), reservedAt, countChanged ? Integer.valueOf(nextCount) : null,
            purpose == null ? null : purpose.other(), purpose == null ? null : purpose.memo());
        if (newAssignee != null) {
            reservation.reassignTo(newAssignee);
        }
        if (itemIds != null) {
            reservationItemRepository.deleteAllOf(shopId, reservation.getId());
            if (!itemIds.isEmpty()) {
                reservationItemRepository.saveAll(
                    itemIds.stream().map(itemId -> ReservationItem.of(shopId, reservation.getId(), itemId)).toList());
            }
        }
        reservationRepository.saveAndFlush(reservation);
        if (newAssignee != null) {
            String reason = request.reassignReason() == null || request.reassignReason().isBlank()
                ? null : request.reassignReason();
            reservationRevisionRepository.save(ReservationRevision.assigneeChanged(
                shopId, reservation.getId(), staff.staffId(), reason, prevAssignee, newAssignee));
        }
        // 재배정했다면 이미 새 담당이 반영된 예약이므로 응답의 assignee는 새 담당이다 (08 19번 재배정 예시)
        return ReservationResponse.changed(reservation, assigneeOf(assigneesByStaffId(shopId), reservation));
    }

    /**
     * 예약 등록·재배정이 쓰는 직원 행을 잠근다(D-88). 담당만 잠그면, INSERT가 등록자({@code created_by_staff_id})·재배정 이력이
     * 요청자({@code changed_by_staff_id})의 FK를 검사하며 그 직원 행에 공유 잠금을 거는 순간 교착이 생길 수 있다(Q가 P에게 맡기는
     * 등록과 P가 Q에게 맡기는 등록이 동시에 오면 서로의 행을 기다림). 그래서 두 행을 <b>id 오름차순</b>으로 먼저 잠가 같은 순서로 줄 세운다.
     */
    private void lockStaffRows(long shopId, long assigneeId, long requesterId) {
        long first = Math.min(assigneeId, requesterId);
        long second = Math.max(assigneeId, requesterId);
        staffReader.lockForAssignment(shopId, first);
        if (second != first) {
            staffReader.lockForAssignment(shopId, second);
        }
    }

    /**
     * 담당으로 맡는 직원이 활성인지 행을 잠근 뒤 잠금 읽기로 다시 본다: 정비사 비활성화(API 50)가 먼저 커밋됐다면 400이다(D-62·D-88). 등록과
     * assigneeId를 보내는 재배정이 쓴다. 일시·목적·메모·항목만 바꾸는 변경은 보지 않는다 — 비활성이 된 정비사가 담당인 예약도
     * 고칠 수 있어야 한다(08 8.1 50).
     */
    private void requireActiveAssigneeLocked(long shopId, long assigneeId) {
        staffReader.requireActiveAssignee(shopId, assigneeId);
    }

    /**
     * 08 16번 입력 검증의 담당: 요청의 {@code assigneeId}가 그 정비소의 사장·정비사여야 한다. 없음·없는 id·다른 정비소 직원은
     * 400 {@code INVALID_INPUT}(필드 {@code assigneeId}, R19·R20·X13). 담당 후보는 {@code account.api}의 한 곳에서 가져온다.
     */
    private ReservationAssignee requireAssignee(long shopId, Long assigneeId) {
        if (assigneeId == null) {
            throw BusinessException.invalidField("assigneeId", "필수 입력입니다.");
        }
        return staffReader.findAssignees(shopId).stream()
            .filter(a -> a.staffId() == assigneeId)
            .findFirst()
            .map(ReservationService::toAssignee)
            .orElseThrow(() -> BusinessException.invalidField("assigneeId", "그 정비소의 사장·정비사를 선택해 주세요."));
    }

    /**
     * 응답의 {@code assignee}(08 15·17·04·16·19번)를 만드는 재료: 그 정비소의 담당 후보를 staffId로 찾게 모은다. 이름과
     * {@code colorIndex}는 {@code account.api}(API 36)와 같은 값이라 계산은 account 한 곳이고 여기서는 옮겨 담는다.
     */
    private Map<Long, ReservationAssignee> assigneesByStaffId(long shopId) {
        return staffReader.findAssigneesIncludingInactive(shopId).stream()
            .collect(Collectors.toMap(AssigneeRef::staffId, ReservationService::toAssignee));
    }

    private static ReservationAssignee toAssignee(AssigneeRef ref) {
        return new ReservationAssignee(ref.staffId(), ref.name(), ref.colorIndex());
    }

    /** 예약의 담당은 복합 FK로 같은 정비소 직원임이 보장된다(07). 없으면 서버 버그이므로 500으로 드러낸다. */
    private static ReservationAssignee assigneeOf(Map<Long, ReservationAssignee> byStaffId, Reservation reservation) {
        ReservationAssignee assignee = byStaffId.get(reservation.getAssigneeStaffId());
        if (assignee == null) {
            throw new IllegalStateException("예약 " + reservation.getId() + "의 담당 " + reservation.getAssigneeStaffId() + " 정보가 없다");
        }
        return assignee;
    }

    /**
     * P2-E1 16·19: 운영시간이 설정된 정비소에서 영업시간 밖·정기 휴무·임시 휴무·휴게면 400 {@code OUTSIDE_BUSINESS_HOURS} + {@code details.reason}.
     * 미설정이면 지금처럼 제한 없음. 판정은 shop이 한 곳에서 하고, 예약 쪽은 {@link BusinessHoursForBooking} 창구(구현은 screen)로만 본다.
     */
    private void requireWithinBusinessHours(long shopId, LocalDateTime reservedAt, int slotCount) {
        // D-21 개정(08 0.4): 차지하는 칸의 시작 시각마다 보고 가장 이른 걸린 칸의 이유 하나. 1칸이면 예전과 같은 한 번
        for (LocalDateTime slot : ReservationSlots.starts(reservedAt, slotCount)) {
            businessHours.findConflict(shopId, slot).ifPresent(reason -> {
                throw new BusinessException(ErrorCode.OUTSIDE_BUSINESS_HOURS, Map.of("reason", reason));
            });
        }
    }

    /**
     * 08 16·19번 R3 (D-22·D-52): 같은 차량에 유효 예약({@link #activeCandidates})이 이미 있으면 409
     * {@code RESERVATION_ACTIVE_EXISTS}와 가장 이른 유효 예약의 번호. 등록과 변경이 이 한 곳을 쓴다.
     * {@code excludeReservationId}는 변경할 때 자기 자신을 빼려는 값이다(등록은 null). 담당 중복({@link #requireNoSlotConflict})과 짝이다.
     */
    private void requireNoActiveReservation(long shopId, long vehicleId, Long excludeReservationId) {
        activeCandidates(shopId, List.of(vehicleId)).stream()
            .filter(r -> !r.getId().equals(excludeReservationId))
            .findFirst()
            .ifPresent(existing -> {
                throw new BusinessException(ErrorCode.RESERVATION_ACTIVE_EXISTS, Map.of("reservationId", existing.getId()));
            });
    }

    /**
     * 08 16·19번 R15·R17·R18·R34·R35: 같은 담당이 시간이 겹치는(D-21 개정, 끝 = 시작은 겹침 아님) 예약·진행중 예약을 이미 가졌으면 409
     * {@code MECHANIC_SLOT_CONFLICT}와 겹친 예약 번호. 같은 시각 다른 담당은 허용하고 취소·완료·노쇼는 막지 않는다.
     * {@code excludeReservationId}는 변경할 때 자기 자신을 빼려는 값이다(등록은 null).
     */
    private void requireNoSlotConflict(long shopId, long assigneeId, LocalDateTime reservedAt, int slotCount, Long excludeReservationId) {
        LocalDateTime from = reservedAt.minusMinutes((long) (ReservationSlots.MAX_COUNT - 1) * ReservationSlots.SLOT_MINUTES);
        reservationRepository.findSlotCandidates(shopId, assigneeId, from, ReservationSlots.end(reservedAt, slotCount), SLOT_BLOCKING_STATUSES)
            .stream()
            .filter(r -> !r.getId().equals(excludeReservationId))
            .filter(r -> ReservationSlots.overlaps(r.getReservedAt(), r.getSlotCount(), reservedAt, slotCount))
            .findFirst()
            .ifPresent(existing -> {
                throw new BusinessException(ErrorCode.MECHANIC_SLOT_CONFLICT, Map.of("reservationId", existing.getId()));
            });
    }

    /**
     * API 40 지난 예약 정정 (04 F-RSV-10, R25~R29, X14, D-53). 순서(08 7.1 40번): 형식(400: 정정할 수 없는 상태 값) → 정비소 소유
     * (404) → 익명화한 고객(409, K22) → 끝난 예약인지(409) → {@code version}(409) → 권한({@link ReservationCorrectionPolicy}, 403) → 지금 값과 같은 필드를
     * 뺀 뒤 바뀐 것이 있는지(400, 둘 다 안 보낸 요청도 여기) → 상태 허용표(409) → {@code @Version} 조건으로 저장. 하나라도 어긋나면 상태·메모·{@code version}·이력
     * 모두 그대로다. 상태와 메모를 함께 고치면 둘 다 허용될 때만 적용하고, 이력은 {@code STATUS}·{@code MEMO} 두 행을 같은
     * 사유·수정자로 같은 트랜잭션에 남긴다.
     */
    @Transactional
    public ReservationResponse correct(LoginStaff staff, long reservationId, ReservationCorrectRequest request) {
        ReservationStatus target = request.status();
        if (target != null && !Reservation.isCorrectTarget(target)) {
            throw BusinessException.invalidField("status", "정정할 수 있는 상태는 완료·취소·노쇼입니다.");
        }
        long shopId = staff.shopId();
        Reservation reservation = getOwned(shopId, reservationId);
        // 익명화한 고객 차량의 예약은 정정하지 않는다(409, K22, chagok-docs#305). 끝난 예약·version 확인보다 먼저
        customerWriter.lockVehicleForRecordEdit(shopId, reservation.getVehicleId());
        reservation.assertCorrectable(request.version());
        ReservationCorrectionPolicy.requireAllowed(staff.isOwner(), staff.staffId() == reservation.getAssigneeStaffId(),
            target != null, request.purposeMemo() != null, LocalDate.now(clock), reservation.getReservedAt().toLocalDate());

        // 지금 값과 같은 필드는 바꾸는 것이 아니다 (08 40번)
        boolean statusChanges = target != null && target != reservation.getStatus();
        String newMemo = request.purposeMemo() == null || request.purposeMemo().isEmpty() ? null : request.purposeMemo();
        boolean memoChanges = request.purposeMemo() != null && !Objects.equals(newMemo, reservation.getPurposeMemo());
        if (!statusChanges && !memoChanges) {
            throw BusinessException.invalidField(target != null ? "status" : "purposeMemo", "바뀐 항목이 없습니다.");
        }

        ReservationStatus prevStatus = reservation.getStatus();
        String prevMemo = reservation.getPurposeMemo();
        if (statusChanges) {
            reservation.correctStatus(target, LocalDateTime.now(clock)); // 허용표 밖이면 여기서 409 — 메모는 아직 바뀌지 않았다
        }
        if (memoChanges) {
            reservation.correctMemo(request.purposeMemo());
        }
        reservationRepository.saveAndFlush(reservation);

        String reason = request.reason() == null || request.reason().isBlank() ? null : request.reason();
        if (statusChanges) {
            reservationRevisionRepository.save(ReservationRevision.statusCorrected(
                shopId, reservation.getId(), staff.staffId(), reason, prevStatus, target));
        }
        if (memoChanges) {
            reservationRevisionRepository.save(ReservationRevision.memoCorrected(
                shopId, reservation.getId(), staff.staffId(), reason, prevMemo, newMemo));
        }
        return ReservationResponse.statusChanged(reservation);
    }

    /**
     * API 41 예약 이력 조회 (08 7.1 41번, X14). 소속 확인은 {@link #getOwned} 한 곳이라 남의 예약은 404다. 이력은
     * {@code created_at} 오름차순, 같으면 id 순이다. 바꾼 사람·담당의 이름은 {@code account.api}로 한 번에 읽는다(N+1 방지).
     */
    @Transactional(readOnly = true)
    public ReservationRevisionListResponse revisions(long shopId, long reservationId) {
        getOwned(shopId, reservationId);
        List<ReservationRevision> rows = reservationRevisionRepository
            .findByShopIdAndReservationIdOrderByCreatedAtAscIdAsc(shopId, reservationId);
        Set<Long> staffIds = new HashSet<>();
        for (ReservationRevision r : rows) {
            staffIds.add(r.getChangedByStaffId());
            if (r.getPrevAssigneeId() != null) {
                staffIds.add(r.getPrevAssigneeId());
            }
            if (r.getNewAssigneeId() != null) {
                staffIds.add(r.getNewAssigneeId());
            }
        }
        Map<Long, String> names = staffIds.isEmpty() ? Map.of() : staffReader.findNames(shopId, staffIds);
        List<ReservationRevisionListResponse.Item> items = rows.stream().map(r -> {
            ReservationRevisionListResponse.Change change = switch (r.getKind()) {
                case STATUS -> new ReservationRevisionListResponse.Change("status",
                    r.getPrevStatus() == null ? null : r.getPrevStatus().name(),
                    r.getNewStatus() == null ? null : r.getNewStatus().name());
                case MEMO -> new ReservationRevisionListResponse.Change("purposeMemo", r.getPrevMemo(), r.getNewMemo());
                case ASSIGNEE -> new ReservationRevisionListResponse.Change("assignee",
                    revisionPerson(r.getPrevAssigneeId(), names), revisionPerson(r.getNewAssigneeId(), names));
            };
            return new ReservationRevisionListResponse.Item(r.getKind(), r.getCreatedAt(),
                revisionPerson(r.getChangedByStaffId(), names), r.getReason(), List.of(change));
        }).toList();
        return new ReservationRevisionListResponse(items);
    }

    private static ReservationRevisionListResponse.Person revisionPerson(Long staffId, Map<Long, String> names) {
        return staffId == null ? null : new ReservationRevisionListResponse.Person(staffId, names.get(staffId));
    }

    /** 정비소 소속 확인의 한 곳. 없거나 다른 정비소 것이면 같은 404 (CONVENTIONS 4장, 08 X-규칙). */
    private Reservation getOwned(long shopId, long reservationId) {
        return reservationRepository.findByIdAndShopId(reservationId, shopId)
            .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
    }

    /**
     * 08 15번: {@code from}이 {@code to}보다 늦거나, 시작·끝을 포함해 42일을 넘으면 400 {@code INVALID_INPUT}. 월 요약(42)도 같은 규칙이라 같은 패키지에서 쓴다.
     * 그 전에 DB로 바꿀 수 있는 날짜인지({@link QueryDateRange}) — {@code to = 9999-12-31}이면 쿼리 끝이 10000-01-01이 되어 500이 났다.
     */
    static void validatePeriod(LocalDate from, LocalDate to) {
        QueryDateRange.require("from", from);
        QueryDateRange.require("to", to);
        if (from.isAfter(to)) {
            throw BusinessException.invalidField("from", "시작일은 종료일보다 늦을 수 없습니다.");
        }
        if (ChronoUnit.DAYS.between(from, to) + 1 > MAX_PERIOD_DAYS) {
            throw BusinessException.invalidField("to", "조회 기간은 최대 " + MAX_PERIOD_DAYS + "일입니다.");
        }
    }

    /** 08 16·19번 R1: 분이 00·30이고 초가 00. */
    private static void requireHalfHour(LocalDateTime reservedAt) {
        if (reservedAt.getMinute() % 30 != 0 || reservedAt.getSecond() != 0 || reservedAt.getNano() != 0) {
            throw BusinessException.invalidField("reservedAt", "30분 단위로 입력해 주세요.");
        }
    }

    /** 08 16·19번 R33 (D-21 개정): 소요 칸은 1~4, 끝 시각은 그날 24:00까지. 어긋나면 400 field slotCount. */
    private static void requireValidSlotCount(LocalDateTime reservedAt, int slotCount) {
        if (!ReservationSlots.isValidCount(slotCount)) {
            throw BusinessException.invalidField("slotCount", "소요 칸은 1~" + ReservationSlots.MAX_COUNT + "칸으로 입력해 주세요.");
        }
        if (!ReservationSlots.endsWithinDay(reservedAt, slotCount)) {
            throw BusinessException.invalidField("slotCount", "예약은 그날 24:00까지 끝나야 합니다.");
        }
    }

    /** 08 16·19번 R2·R7: 날짜가 어제 이전이면 400. 오늘의 지난 시각은 허용한다 (D-23). */
    private void requireNotPastDate(LocalDateTime reservedAt) {
        if (reservedAt.toLocalDate().isBefore(LocalDate.now(clock))) {
            throw new BusinessException(ErrorCode.RESERVATION_PAST_DATE);
        }
    }

    /** 08 16·19번 X11: 항목 중복 없음, 그 정비소의 쓰는 항목만. */
    private void requireValidItems(long shopId, List<Long> itemIds) {
        if (new HashSet<>(itemIds).size() != itemIds.size()) {
            throw BusinessException.invalidField("purpose.itemIds", "같은 항목을 두 번 고를 수 없습니다.");
        }
        itemReader.requireActiveItems(shopId, itemIds, "purpose.itemIds");
    }

    private static List<Long> purposeItemIds(ReservationCreateRequest.Purpose purpose) {
        if (purpose == null || purpose.itemIds() == null) {
            return List.of();
        }
        if (purpose.itemIds().stream().anyMatch(Objects::isNull)) {
            // 빈 칸을 "항목 없음"으로 삼켜 통과시키지 않는다 (05 POL-120~129)
            throw BusinessException.invalidField("purpose.itemIds", "항목 번호가 비어 있습니다.");
        }
        return List.copyOf(purpose.itemIds());
    }

    /**
     * 고른 항목 이름을 {@code ·}로 잇고, 기타를 골랐으면 맨 끝에 "기타"를 붙인다(예: {@code 배터리·기타}).
     * 항목은 화면 순서({@code sortOrder})를 따른다. 항목도 기타도 없으면 null (08 15번).
     */
    private static String purposeSummary(Reservation reservation, List<ReservationItem> chosen,
                                         Map<Long, ItemRef> itemRefs) {
        List<String> names = new ArrayList<>();
        chosen.stream()
            .map(c -> itemRefs.get(c.getServiceItemId()))
            .filter(Objects::nonNull)
            .sorted(Comparator.comparingInt(ItemRef::sortOrder))
            .forEach(ref -> names.add(ref.name()));
        if (reservation.isPurposeOther()) {
            names.add("기타");
        }
        return names.isEmpty() ? null : String.join("·", names);
    }
}
