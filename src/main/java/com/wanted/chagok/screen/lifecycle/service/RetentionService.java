package com.wanted.chagok.screen.lifecycle.service;

import com.wanted.chagok.domain.contact.api.ContactWriter;
import com.wanted.chagok.domain.customer.api.CustomerReader;
import com.wanted.chagok.domain.customer.api.CustomerWriter;
import com.wanted.chagok.domain.customer.api.RetentionCandidate;
import com.wanted.chagok.domain.customer.api.VehicleRef;
import com.wanted.chagok.domain.maintenance.api.MaintenanceReader;
import com.wanted.chagok.domain.reservation.api.ReservationReader;
import com.wanted.chagok.global.audit.AuditLog;
import com.wanted.chagok.global.audit.AuditLog.Event;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.global.web.PageLimit;
import com.wanted.chagok.global.web.PageSlice;
import com.wanted.chagok.global.web.SortSpec;
import com.wanted.chagok.global.web.SortSpec.Direction;
import com.wanted.chagok.screen.lifecycle.dto.AnonymizeResponse;
import com.wanted.chagok.screen.lifecycle.dto.RetentionDueResponse;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * API 48·49 보관 기간 경과 고객 목록·익명화 조립 (08 8.4, 04 F-CUS-11, 05 POL-42~45). 기준일과 5년 판정은 여러 도메인(고객 등록일·정비 방문·
 * 예약)에 걸치므로 여기서 각 {@code api}를 불러 묶는다(D-74, CONVENTIONS 5장). <b>기준일·5년 판정은 이 클래스의 {@link #baseDate}·
 * {@link #isRetentionReached} 한 곳</b>이고 48과 49가 같이 쓴다. 마지막 방문일은 {@code MaintenanceReader.findVisitDates} 한 곳이다
 * (CONVENTIONS 4장 「방문」 행: 외부 기록만 있는 방문 제외).
 *
 * <p>49 순서는 08 8.4와 같다: 형식(400, Controller) → 정비소 소유(404)·이미 익명화(409 {@code INVALID_STATUS_TRANSITION}, 둘 다
 * {@code CustomerWriter.lockCustomerForAnonymize}) → 5년 미경과(409 {@code RETENTION_NOT_REACHED}) → 유효 예약(409
 * {@code HAS_ACTIVE_RESERVATION}) → 저장(고객·차량 익명화 + 연락 기록 메모 비우기). 판정 전에 차량(id 오름차순) → 고객 순으로 행을 잠그므로(43~45와 같은 순서) 판정과 저장 사이에
 * 예약·기록이 새로 생기지 않는다. 잠금은 이 트랜잭션의 첫 고객 읽기여야 한다({@link LifecycleService} 설명과 같다).
 */
@Service
public class RetentionService {

    /** 보관 기간 (05 POL-42, 04 F-CUS-11). */
    static final int RETENTION_YEARS = 5;

    private final CustomerReader customerReader;
    private final CustomerWriter customerWriter;
    private final MaintenanceReader maintenanceReader;
    private final ReservationReader reservationReader;
    private final ContactWriter contactWriter;
    private final Clock clock;

    public RetentionService(CustomerReader customerReader, CustomerWriter customerWriter,
                            MaintenanceReader maintenanceReader, ReservationReader reservationReader, ContactWriter contactWriter,
                            Clock clock) {
        this.customerReader = customerReader;
        this.customerWriter = customerWriter;
        this.maintenanceReader = maintenanceReader;
        this.reservationReader = reservationReader;
        this.contactWriter = contactWriter;
        this.clock = clock;
    }

    /** 48 정렬 필드 → 기본 방향 (P2-E5 규약 3장). 기본 {@code baseDate} 오름차순 = 오래 지난 순(기존 48과 같다). */
    public static final Map<String, Direction> SORTS = Map.of(
        "baseDate", Direction.ASC,
        "lastVisitDate", Direction.DESC,
        "createdAt", Direction.DESC,
        "name", Direction.ASC);
    public static final String DEFAULT_SORT = "baseDate";

    private static final RetentionDueResponse.Criteria CRITERIA =
        new RetentionDueResponse.Criteria(RETENTION_YEARS, RetentionDueResponse.BASIS);

    @Transactional(readOnly = true)
    public RetentionDueResponse list(long shopId, PageLimit limit) {
        return list(shopId, null, limit, SortSpec.parse(null, SORTS, DEFAULT_SORT));
    }

    /**
     * API 48. 기준일 + 5년 ≤ 오늘(서버 Clock, 서울 날짜)인 고객만. {@code q}(P2-E5)는 이름·연락처 일부(공백·하이픈 무시)이고, 검색·정렬은
     * 경과 고객 전체에 한 뒤 쪽을 자른다. 같은 값은 고객 id 오름차순(08 8.4 기존 순서), 값 없음(최근 방문 없음)은 맨 뒤.
     * LIMIT: 후보를 전부 읽어 메모리에서 거르고 자른다({@code CustomerReader.findRetentionCandidates} 참고, 정비소당 고객 수백 명 가정).
     */
    @Transactional(readOnly = true)
    public RetentionDueResponse list(long shopId, String q, PageLimit limit, SortSpec sort) {
        LocalDate today = LocalDate.now(clock);
        List<RetentionCandidate> candidates = customerReader.findRetentionCandidates(shopId);
        Map<Long, List<LocalDate>> visitDates = maintenanceReader.findVisitDates(shopId,
            candidates.stream().flatMap(c -> c.vehicles().stream()).map(VehicleRef::vehicleId).toList());

        List<Row> due = candidates.stream()
            .map(c -> new Row(c, toItem(c, visitDates)))
            .filter(row -> isRetentionReached(row.item().baseDate(), today))
            .toList();
        String keyword = normalize(q);
        List<Row> found = keyword.isEmpty() ? due : due.stream().filter(row -> matches(row.candidate(), keyword)).toList();
        Comparator<Row> order = sort.comparator(row -> key(sort.field(), row),
            Comparator.comparingLong((Row row) -> row.item().customerId()));
        PageSlice<Row> slice = PageSlice.of(found.stream().sorted(order).toList(), limit);
        return new RetentionDueResponse(slice.items().stream().map(Row::item).toList(), slice.page(), slice.size(),
            slice.totalElements(), slice.totalPages(), due.size(), CRITERIA);
    }

    private static String normalize(String q) {
        return q == null ? "" : q.replaceAll("[\\s-]+", "");
    }

    /** 이름·연락처 일부 (05 검색과 같은 정규화). 연락처는 비교에만 쓰고 응답·로그에 싣지 않는다. */
    private static boolean matches(RetentionCandidate c, String keyword) {
        return normalize(c.name()).contains(keyword) || (c.phone() != null && normalize(c.phone()).contains(keyword));
    }

    @SuppressWarnings("rawtypes")
    private static Comparable key(String field, Row row) {
        return switch (field) {
            case "baseDate" -> row.item().baseDate();
            case "lastVisitDate" -> row.item().lastVisitDate();
            case "createdAt" -> row.candidate().registeredDate();
            case "name" -> row.item().name();
            default -> throw new IllegalStateException("정렬 필드: " + field);
        };
    }

    private record Row(RetentionCandidate candidate, RetentionDueResponse.Item item) {
    }

    /**
     * API 49. 비활성 고객도 익명화할 수 있다(08 8.4). 요청에 {@code version}은 없고, 읽은 뒤 저장 사이에 22·23 수정과 겹쳐
     * 낙관적 락이 충돌하면 409 {@code CONCURRENT_MODIFICATION}이다.
     */
    @Transactional
    public AnonymizeResponse anonymize(long shopId, long customerId) {
        RetentionCandidate customer = customerWriter.lockCustomerForAnonymize(shopId, customerId);
        List<Long> vehicleIds = customer.vehicles().stream().map(VehicleRef::vehicleId).toList();
        LocalDate base = baseDate(customer, maintenanceReader.findVisitDates(shopId, vehicleIds)).baseDate();
        if (!isRetentionReached(base, LocalDate.now(clock))) {
            throw new BusinessException(ErrorCode.RETENTION_NOT_REACHED);
        }
        requireNoActiveReservation(shopId, vehicleIds);
        LocalDateTime anonymizedAt = customerWriter.anonymizeCustomer(shopId, customerId);
        // 연락 기록 memo는 비운다(PM 답 2026-12-01). 정비·예약 메모는 보존한다. 같은 트랜잭션이라 함께 취소된다
        contactWriter.clearMemosForAnonymization(shopId, customerId);
        AuditLog.ok(Event.CUSTOMER_ANONYMIZED, AuditLog.customer(customerId));
        return new AnonymizeResponse(customerId, anonymizedAt);
    }

    private RetentionDueResponse.Item toItem(RetentionCandidate c, Map<Long, List<LocalDate>> visitDates) {
        BaseDate base = baseDate(c, visitDates);
        return new RetentionDueResponse.Item(c.customerId(), c.name(), base.lastVisitDate(), base.baseDate(),
            c.vehicles().stream().map(v -> new RetentionDueResponse.VehicleItem(v.vehicleId(), v.plateNumber())).toList());
    }

    /**
     * 기준일 = 그 고객 차량들의 마지막 방문일, 방문이 없으면 고객 등록일 (04 F-CUS-11). 차량이 여러 대면 가장 늦은 방문이다.
     * 방문일이 등록일보다 앞서도(과거 날짜로 입력한 기록) 방문이 있으면 방문일이 기준이다.
     */
    static BaseDate baseDate(RetentionCandidate c, Map<Long, List<LocalDate>> visitDates) {
        LocalDate last = c.vehicles().stream()
            .flatMap(v -> visitDates.getOrDefault(v.vehicleId(), List.of()).stream())
            .filter(Objects::nonNull)
            .max(LocalDate::compareTo)
            .orElse(null);
        return new BaseDate(last, last != null ? last : c.registeredDate());
    }

    /**
     * 기준일 + 5년 ≤ 오늘이면 경과다 (기준일 + 5년 = 오늘이면 경과). 2/29가 기준일이면 {@code plusYears}가 평년의 2/28로 맞춘다
     * (문서에 없는 경계라 이 규칙을 PR에 적는다).
     */
    static boolean isRetentionReached(LocalDate baseDate, LocalDate today) {
        return !baseDate.plusYears(RETENTION_YEARS).isAfter(today);
    }

    private void requireNoActiveReservation(long shopId, Collection<Long> vehicleIds) {
        if (!reservationReader.findActiveByVehicleIds(shopId, vehicleIds).isEmpty()) {
            throw new BusinessException(ErrorCode.HAS_ACTIVE_RESERVATION);
        }
    }

    record BaseDate(LocalDate lastVisitDate, LocalDate baseDate) {
    }
}
