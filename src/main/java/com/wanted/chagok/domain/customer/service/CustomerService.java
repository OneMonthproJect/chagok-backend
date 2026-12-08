package com.wanted.chagok.domain.customer.service;

import com.wanted.chagok.domain.customer.api.ConsentHistoryEntry;
import com.wanted.chagok.domain.customer.api.ConsentSource;
import com.wanted.chagok.domain.customer.api.CustomerPage;
import com.wanted.chagok.domain.customer.api.CustomerReader;
import com.wanted.chagok.domain.customer.api.CustomerRef;
import com.wanted.chagok.domain.customer.api.CustomerStatus;
import com.wanted.chagok.domain.customer.api.CustomerWriter;
import com.wanted.chagok.domain.customer.api.RetentionCandidate;
import com.wanted.chagok.domain.customer.api.VehicleListRow;
import com.wanted.chagok.domain.customer.api.VehicleRef;
import com.wanted.chagok.domain.customer.api.VehicleSummary;
import com.wanted.chagok.domain.customer.dto.CustomerCreateRequest;
import com.wanted.chagok.domain.customer.dto.CustomerCreateResponse;
import com.wanted.chagok.domain.customer.dto.CustomerUpdateRequest;
import com.wanted.chagok.domain.customer.dto.CustomerUpdateResponse;
import com.wanted.chagok.domain.customer.dto.VehicleAddResponse;
import com.wanted.chagok.domain.customer.dto.VehicleDetailResponse;
import com.wanted.chagok.domain.customer.dto.VehicleModelListResponse;
import com.wanted.chagok.domain.customer.dto.VehicleUpdateRequest;
import com.wanted.chagok.domain.customer.dto.VehicleUpdateResponse;
import com.wanted.chagok.domain.customer.entity.Customer;
import com.wanted.chagok.domain.customer.entity.CustomerConsentHistory;
import com.wanted.chagok.domain.customer.entity.Vehicle;
import com.wanted.chagok.domain.customer.repository.CustomerConsentHistoryRepository;
import com.wanted.chagok.domain.customer.repository.CustomerRepository;
import com.wanted.chagok.domain.customer.repository.VehicleCustomerId;
import com.wanted.chagok.domain.customer.repository.VehicleRepository;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.global.web.MileageRange;
import com.wanted.chagok.global.web.PageLimit;
import com.wanted.chagok.global.web.PageSlice;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 고객·차량 검색(F-CUS-01)·등록(F-CUS-02)과 다른 도메인에 주는 읽기 계약 구현.
 * 차량 추가(API 08)·차량 상세(API 09)도 이 클래스가 맡는다. 고객 상세(API 07)는 screen/visit이 이 클래스의 읽기 계약({@code getOwnedCustomer})으로 읽는다.
 * 정비소 데이터는 모두 {@code shopId}(토큰)로만 조회한다.
 */
@Service
@Transactional(readOnly = true)
public class CustomerService implements CustomerReader, CustomerWriter {

    private static final int MIN_MODEL_YEAR = 1980;

    private final CustomerRepository customers;
    private final VehicleRepository vehicles;
    private final CustomerConsentHistoryRepository consentHistories;
    private final Clock clock;

    public CustomerService(CustomerRepository customers, VehicleRepository vehicles,
                           CustomerConsentHistoryRepository consentHistories, Clock clock) {
        this.customers = customers;
        this.vehicles = vehicles;
        this.consentHistories = consentHistories;
        this.clock = clock;
    }

    /**
     * API 05. 비어 있는 {@code q}는 전체. 검색어의 공백·하이픈은 무시한다. 검색은 저장된 전체 번호로 하고,
     * 응답의 {@code phone}만 마스킹한다(08 0.5, F-CUS-07).
     * 쪽 나누기는 DB가 한다(등록순 = id). 요청 쪽이 마지막 쪽보다 크면 마지막 쪽을 다시 읽어 돌려준다(P2-E5 규약, 응답 {@code page}가 실제 쪽).
     */
    @Override
    public CustomerPage search(long shopId, String q, PageLimit limit, boolean includeInactive, boolean newestFirst) {
        Sort sort = Sort.by(newestFirst ? Sort.Direction.DESC : Sort.Direction.ASC, "id");
        Page<Customer> result = findCustomers(shopId, q, includeInactive, PageRequest.of(limit.page(), limit.size(), sort));
        int page = limit.page();
        int last = PageSlice.lastPage(result.getTotalPages());
        if (page > last) {
            page = last;
            result = findCustomers(shopId, q, includeInactive, PageRequest.of(page, limit.size(), sort));
        }
        return new CustomerPage(toItems(shopId, result.getContent()), page, limit.size(), result.getTotalElements(),
            result.getTotalPages());
    }

    // LIMIT: 정렬 키가 다른 도메인 값(방문·점검 예정)이라 조건에 맞는 그 정비소 고객을 전부 읽는다(정비소당 수백 명 가정, 48과 같다)
    @Override
    public List<CustomerPage.Item> searchAll(long shopId, String q, boolean includeInactive) {
        return toItems(shopId,
            findCustomers(shopId, q, includeInactive, Pageable.unpaged(Sort.by(Sort.Direction.DESC, "id"))).getContent());
    }

    @Override
    public long countCustomers(long shopId, boolean includeInactive) {
        return customers.findByShopIdAndStatusIn(shopId, statuses(includeInactive), PageRequest.of(0, 1)).getTotalElements();
    }

    /** 비어 있는 {@code q}는 전체. 검색어의 공백·하이픈은 무시한다. 익명화 고객은 includeInactive와 관계없이 나오지 않는다 (08 05, K13). */
    private Page<Customer> findCustomers(long shopId, String q, boolean includeInactive, Pageable pageable) {
        String keyword = q == null ? "" : q.replaceAll("[\\s-]+", "");
        List<CustomerStatus> statuses = statuses(includeInactive);
        if (keyword.isEmpty()) {
            return customers.findByShopIdAndStatusIn(shopId, statuses, pageable);
        }
        String pattern = likePattern(keyword);
        // 차량번호에 걸린 고객 id를 먼저 구해 고객 쿼리에 넣는다(고객마다 차량을 되묻지 않는다). 한두 글자 검색어처럼 id가 너무 많으면
        // 목록이 커지므로 예전 쿼리(같은 결과)로 돌린다.
        List<Long> plateCustomerIds = vehicles.findCustomerIdsByPlateLike(shopId, pattern);
        if (plateCustomerIds.size() > PLATE_ID_LIST_LIMIT) {
            return customers.search(shopId, pattern, statuses, pageable);
        }
        return customers.searchWithPlateIds(shopId, pattern, statuses,
            plateCustomerIds.isEmpty() ? List.of(NO_CUSTOMER_ID) : plateCustomerIds, pageable);
    }

    // LIMIT: CustomerReader.findVehicleRows 참고(정비소당 차량 수백~수천 대 가정, 전부 읽음)
    @Override
    public List<VehicleListRow> findVehicleRows(long shopId, boolean includeInactive) {
        Map<Long, Customer> byId = customers.findByShopIdAndStatusInOrderByIdAsc(shopId, statuses(includeInactive)).stream()
            .collect(Collectors.toMap(Customer::getId, Function.identity()));
        if (byId.isEmpty()) {
            return List.of();
        }
        return vehicles.findByShopIdAndCustomerIdInOrderByIdAsc(shopId, byId.keySet()).stream()
            .filter(v -> includeInactive || v.isActive())
            .sorted(Comparator.comparing(Vehicle::getId).reversed())
            .map(v -> {
                Customer c = byId.get(v.getCustomerId());
                return new VehicleListRow(v.getId(), v.getPlateNumber(), v.getModel(), v.getModelYear(),
                    v.getLatestMileage(), v.isActive(), c.getId(), c.getName(), c.getStatus(), maskPhone(c.getPhone()));
            })
            .toList();
    }

    private static List<CustomerStatus> statuses(boolean includeInactive) {
        return includeInactive
            ? List.of(CustomerStatus.ACTIVE, CustomerStatus.INACTIVE)
            : List.of(CustomerStatus.ACTIVE);
    }

    /** 차량은 고객마다 묶어 한 번에 읽고, 응답의 {@code phone}만 마스킹한다(검색은 저장된 전체 번호, 08 0.5, F-CUS-07). */
    private List<CustomerPage.Item> toItems(long shopId, List<Customer> found) {
        List<Long> customerIds = found.stream().map(Customer::getId).toList();
        Map<Long, List<CustomerPage.VehicleItem>> vehiclesByCustomer = customerIds.isEmpty()
            ? Map.of()
            : vehicles.findByShopIdAndCustomerIdInOrderByIdAsc(shopId, customerIds).stream()
                .collect(Collectors.groupingBy(Vehicle::getCustomerId,
                    Collectors.mapping(v -> new CustomerPage.VehicleItem(v.getId(), v.getPlateNumber()),
                        Collectors.toList())));
        return found.stream()
            .map(c -> new CustomerPage.Item(c.getId(), c.getName(), maskPhone(c.getPhone()), c.isConsent(),
                vehiclesByCustomer.getOrDefault(c.getId(), List.of()), c.getStatus()))
            .toList();
    }

    // LIMIT: CustomerReader.findRetentionCandidates 참고(정비소당 고객 수백 명 단위 가정, 전부 읽음)
    @Override
    public List<RetentionCandidate> findRetentionCandidates(long shopId) {
        List<Customer> found = customers.findByShopIdAndStatusInOrderByIdAsc(shopId,
            List.of(CustomerStatus.ACTIVE, CustomerStatus.INACTIVE));
        if (found.isEmpty()) {
            return List.of();
        }
        Map<Long, List<VehicleRef>> byCustomer = vehicles
            .findByShopIdAndCustomerIdInOrderByIdAsc(shopId, found.stream().map(Customer::getId).toList()).stream()
            .collect(Collectors.groupingBy(Vehicle::getCustomerId,
                Collectors.mapping(CustomerService::toVehicleRef, Collectors.toList())));
        return found.stream()
            .map(c -> new RetentionCandidate(c.getId(), c.getName(), c.getPhone(), c.getCreatedAt().toLocalDate(),
                byCustomer.getOrDefault(c.getId(), List.of())))
            .toList();
    }

    @Override
    public long countRegistered(long shopId, LocalDate from, LocalDate to) {
        return customers.countByShopIdAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(shopId, from.atStartOfDay(),
            to.plusDays(1).atStartOfDay());
    }

    // LIMIT: 정비소당 차량 수백~수천 대 가정(전부 읽음). 넘으면 기간 안 방문 차량만 읽는 집계 쿼리로 바꾼다
    @Override
    public Map<Long, Long> findVehicleCustomerIds(long shopId) {
        return vehicles.findVehicleCustomerIds(shopId).stream()
            .collect(Collectors.toMap(VehicleCustomerId::vehicleId, VehicleCustomerId::customerId));
    }

    /** API 61 응답 상한 (chagok-docs#317 issuecomment-7364602686, PM 승인 300) */
    static final int VEHICLE_MODEL_LIMIT = 300;

    /**
     * API 61 우리 정비소 등록 차종: 묶음·대상·정렬은 {@link VehicleRepository#findModelGroups} 한 곳. 차종 밖의 값은 싣지 않고 로그에 남기지 않는다.
     */
    public VehicleModelListResponse findVehicleModels(long shopId) {
        List<Object[]> rows = vehicles.findModelGroups(shopId, VEHICLE_MODEL_LIMIT);
        List<VehicleModelListResponse.Item> items = rows.stream()
            .map(row -> new VehicleModelListResponse.Item((String) row[0], ((Number) row[1]).longValue(), toDateTime(row[2])))
            .toList();
        long totalModels = rows.isEmpty() ? 0 : ((Number) rows.get(0)[3]).longValue();
        return new VehicleModelListResponse(items, totalModels);
    }

    /** 네이티브 조회의 DATETIME 값(드라이버·Hibernate 설정에 따라 Timestamp 또는 LocalDateTime) → LocalDateTime */
    private static LocalDateTime toDateTime(Object value) {
        if (value instanceof LocalDateTime dateTime) {
            return dateTime;
        }
        if (value instanceof Timestamp timestamp) {
            return timestamp.toLocalDateTime();
        }
        throw new IllegalStateException("unexpected DATETIME type: " + (value == null ? "null" : value.getClass().getSimpleName()));
    }

    /** API 06. 고객과 첫 차량을 한 트랜잭션으로 저장한다. 차량번호 중복은 막지 않는다 (04 F-CUS-02). */
    @Transactional
    public CustomerCreateResponse register(long shopId, long staffId, CustomerCreateRequest request) {
        CustomerCreateRequest.VehicleInput input = request.vehicle();
        checkModelYearUpperBound(input.modelYear(), "vehicle.modelYear");
        Customer customer = customers.save(
            Customer.register(shopId, request.name(), request.phone(), request.consent()));
        recordConsent(customer, staffId, ConsentSource.REGISTER); // 등록 때 1행 (P2-B5)
        Vehicle vehicle = vehicles.save(Vehicle.register(shopId, customer.getId(), input.plateNumber(),
            input.model(), input.modelYear(), input.mileage()));
        return new CustomerCreateResponse(customer.getId(), vehicle.getId());
    }

    /**
     * API 08. 기존 고객에 차량을 추가한다(차종 필수, 요청 모양은 06의 {@code vehicle}과 같다). 없거나 남의 정비소 고객이면
     * 404이고 차량을 저장하지 않는다(X17, D-63 B11). 차량번호 중복은 막지 않는다.
     */
    @Transactional
    public VehicleAddResponse addVehicle(long shopId, long customerId, CustomerCreateRequest.VehicleInput input) {
        // 잠금 읽기: 고객 비활성화(43)·삭제(45)·익명화(49)와 겹쳐도 커밋된 최신 상태로 판정한다 (일반 읽기는 낡은 ACTIVE를 볼 수 있다).
        // 잠금 순서도 그쪽과 같게 차량 → 고객이다. 고객을 먼저 잠그고 새 차량을 넣으면, 그쪽이 쥔 그 고객의 차량 범위(갭)에서 기다리다
        // 서로를 기다려 교착이 난다 (#277, VehicleAddLockOrderDbTest).
        vehicles.findForUpdateByShopIdAndCustomerIdOrderByIdAsc(shopId, customerId);
        Customer customer = lockOwnedCustomer(shopId, customerId);
        customer.requireActive(); // 비활성·익명화 고객에는 차량을 더하지 않는다 (04 F-CUS-10)
        checkModelYearUpperBound(input.modelYear(), "modelYear");
        Vehicle vehicle = vehicles.save(Vehicle.register(shopId, customer.getId(), input.plateNumber(),
            input.model(), input.modelYear(), input.mileage()));
        return new VehicleAddResponse(customer.getId(), vehicle.getId());
    }

    /** API 09. 차량과 그 고객(연락처 전체, D-40). 없거나 남의 정비소 차량이면 404 (X2). */
    public VehicleDetailResponse getVehicleDetail(long shopId, long vehicleId) {
        Vehicle vehicle = findOwnedVehicle(shopId, vehicleId, false);
        Customer customer = getOwned(shopId, vehicle.getCustomerId());
        return VehicleDetailResponse.of(vehicle, customer);
    }

    /**
     * API 22. 보낸 필드만 바꾼다. 순서(08 22): 정비소 소유(404) → {@code version} 일치(409). 형식 검증(400)은 요청 DTO가 먼저 한다.
     * 값이 모두 같으면 저장해도 바뀐 게 없어 200 그대로 {@code version}도 오르지 않는다. 읽은 뒤 저장 사이의 충돌은
     * {@code @Version}이 잡는다(flush 때 409). flush 뒤에야 {@code version}이 올라 있다. 고객 행을 잠가 읽어서, 익명화(49)와 겹쳐도
     * 판정과 저장 사이에 상태가 바뀌지 않는다(차량을 잠그지 않아 49의 차량 → 고객 잠금 순서와 서로 기다리지 않는다).
     */
    @Transactional
    public CustomerUpdateResponse updateCustomer(long shopId, long staffId, long customerId, CustomerUpdateRequest request) {
        Customer customer = lockOwnedCustomer(shopId, customerId);
        customer.requireEditable(); // 익명화된 고객은 고치지 못한다(지운 이름·연락처가 되살아나지 않게). version 비교보다 먼저
        customer.requireVersion(request.version());
        boolean consentBefore = customer.isConsent();
        customer.update(request.name(), request.phone(), request.consent());
        customers.saveAndFlush(customer);
        if (customer.isConsent() != consentBefore) { // 동의가 실제로 바뀔 때만 1행 (P2-B5)
            recordConsent(customer, staffId, ConsentSource.UPDATE);
        }
        return CustomerUpdateResponse.of(customer);
    }

    /**
     * API 23. 순서(08 23): 정비소 소유(404) → 연식 상한(400) → {@code version} 일치(409). 방문 기록(12)이 최근 주행거리를 바꾸면
     * {@code vehicle.version}도 올라가므로, 수정 폼을 연 사이 방문 기록이 저장되면 여기서 409다(의도된 동작). 차량 → 고객 순으로
     * 행을 잠가 읽어(43~49와 같은 순서) 익명화(49)와 겹쳐도 판정과 저장 사이에 상태가 바뀌지 않는다.
     */
    @Transactional
    public VehicleUpdateResponse updateVehicle(long shopId, long vehicleId, VehicleUpdateRequest request) {
        Vehicle vehicle = findOwnedVehicle(shopId, vehicleId, true);
        // 익명화된 고객의 차량은 고치지 못한다(`익명-{id}` 번호가 실제 번호로 덮이지 않게). 소유 확인 다음, 연식·version 확인보다 먼저
        lockOwnedCustomer(shopId, vehicle.getCustomerId()).requireEditable();
        checkModelYearUpperBound(request.modelYear(), "modelYear");
        vehicle.requireVersion(request.version());
        vehicle.update(request.plateNumber(), request.model(), request.modelYear(), request.latestMileage());
        vehicles.saveAndFlush(vehicle);
        return VehicleUpdateResponse.of(vehicle);
    }

    /**
     * 차량이 우리 정비소 것인지 확인한다. 없거나 남의 정비소 것이면 같은 404 (D-12). 차량 소속 확인은 여기 한 곳이다.
     * {@code forUpdate}면 행을 잠가 읽는다(트랜잭션 종료까지).
     */
    private Vehicle findOwnedVehicle(long shopId, long vehicleId, boolean forUpdate) {
        return (forUpdate ? vehicles.findForUpdateByIdAndShopId(vehicleId, shopId) : vehicles.findByIdAndShopId(vehicleId, shopId))
            .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
    }

    private static VehicleRef toVehicleRef(Vehicle v) {
        return new VehicleRef(v.getId(), v.getCustomerId(), v.getPlateNumber(), v.getModel(), v.getModelYear(),
            v.getLatestMileage(), v.isActive());
    }

    /** 연식의 상한(현재 연도 + 1)은 시각이 필요해 Bean Validation 대신 {@code Clock}으로 확인한다 (D-63 B04). */
    private void checkModelYearUpperBound(Integer modelYear, String field) {
        int maxYear = LocalDate.now(clock).getYear() + 1;
        if (modelYear != null && modelYear > maxYear) {
            throw invalidModelYear(field, maxYear);
        }
    }

    private static BusinessException invalidModelYear(String field, int maxYear) {
        return BusinessException.invalidField(field, MIN_MODEL_YEAR + "년부터 " + maxYear + "년까지 입력할 수 있습니다.");
    }

    /** 동의 이력 1행. 고객 저장과 같은 트랜잭션이라 함께 롤백된다. 값은 저장한 고객의 지금 동의 값이다. */
    private void recordConsent(Customer customer, long staffId, ConsentSource source) {
        consentHistories.save(CustomerConsentHistory.of(customer.getShopId(), customer.getId(), customer.isConsent(),
            LocalDateTime.now(clock), staffId, source));
    }

    /** 고객이 우리 정비소 것인지 확인한다. 없거나 남의 정비소 것이면 같은 404 (D-12). 차량 추가(API 08)·차량 상세(API 09)와 읽기 계약 {@code getOwnedCustomer}가 쓴다. */
    public Customer getOwned(long shopId, long customerId) {
        return customers.findByIdAndShopId(customerId, shopId)
            .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
    }

    @Override
    public List<ConsentHistoryEntry> findConsentHistory(long shopId, long customerId) {
        getOwned(shopId, customerId);
        return consentHistories.findByShopIdAndCustomerIdOrderByChangedAtDescIdDesc(shopId, customerId).stream()
            .map(h -> new ConsentHistoryEntry(h.isConsent(), h.getChangedAt(), h.getSource(), h.getChangedByStaffId()))
            .toList();
    }

    @Override
    public VehicleRef getOwnedVehicle(long shopId, long vehicleId) {
        return toVehicleRef(findOwnedVehicle(shopId, vehicleId, false));
    }

    /** 방문 저장의 첫 차량 조회: 행을 잠가 읽는다(트랜잭션 종료까지). 호출한 쪽(maintenance)의 쓰기 트랜잭션에 참여한다. */
    @Override
    @Transactional
    public VehicleRef getOwnedVehicleForVisit(long shopId, long vehicleId) {
        Vehicle vehicle = findOwnedVehicle(shopId, vehicleId, true);
        // 잠금 순서는 차량 → 고객 (고객 비활성화 43과 서로 기다리다 멈추지 않게). 잠금 읽기라 43이 막 커밋한 상태를 본다.
        Customer customer = lockOwnedCustomer(shopId, vehicle.getCustomerId());
        vehicle.requireActive();
        customer.requireActive();
        return toVehicleRef(vehicle);
    }

    /** 37·40 준비: 차량 → 고객을 잠가 읽고 익명화한 고객이면 409(K22). 상태 판정은 Entity({@link Customer#requireEditable}, 22·23과 같은 규칙). */
    @Override
    @Transactional
    public void lockVehicleForRecordEdit(long shopId, long vehicleId) {
        Vehicle vehicle = findOwnedVehicle(shopId, vehicleId, true);
        lockOwnedCustomer(shopId, vehicle.getCustomerId()).requireEditable();
    }

    @Override
    public Map<Long, VehicleSummary> findVehicleSummaries(long shopId, Collection<Long> vehicleIds) {
        if (vehicleIds == null || vehicleIds.isEmpty()) {
            return Map.of();
        }
        return new HashMap<>(vehicles.findSummaries(shopId, vehicleIds).stream()
            .collect(Collectors.toMap(VehicleSummary::vehicleId, Function.identity())));
    }

    @Override
    public Map<Long, VehicleSummary> findWorkableVehicleSummaries(long shopId, Collection<Long> vehicleIds) {
        if (vehicleIds == null || vehicleIds.isEmpty()) {
            return Map.of();
        }
        return new HashMap<>(vehicles.findWorkableSummaries(shopId, vehicleIds).stream()
            .collect(Collectors.toMap(VehicleSummary::vehicleId, Function.identity())));
    }

    @Override
    public Map<Long, VehicleRef> findVehicleRefs(long shopId, Collection<Long> vehicleIds) {
        if (vehicleIds == null || vehicleIds.isEmpty()) {
            return Map.of();
        }
        return new HashMap<>(vehicles.findByShopIdAndIdIn(shopId, vehicleIds).stream()
            .collect(Collectors.toMap(Vehicle::getId, CustomerService::toVehicleRef)));
    }

    @Override
    public String maskPhone(String phone) {
        return PhoneMasker.mask(phone);
    }

    @Override
    public CustomerRef getOwnedCustomer(long shopId, long customerId) {
        Customer customer = getOwned(shopId, customerId);
        List<VehicleRef> refs = vehicles.findByShopIdAndCustomerIdInOrderByIdAsc(shopId, List.of(customerId)).stream()
            .map(CustomerService::toVehicleRef)
            .toList();
        return toCustomerRef(customer, refs);
    }

    private static CustomerRef toCustomerRef(Customer customer, List<VehicleRef> refs) {
        return new CustomerRef(customer.getId(), customer.getName(), customer.getPhone(), customer.isConsent(), refs,
            customer.getVersion(), customer.getStatus());
    }

    private Customer lockOwnedCustomer(long shopId, long customerId) {
        return customers.findForUpdateByIdAndShopId(customerId, shopId)
            .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
    }

    // ---- 고객·차량 비활성화·삭제 (F-CUS-10, API 43~47). 잠금 순서는 항상 차량(id 오름차순) → 고객 ----

    /** 그 고객의 차량(id 오름차순)을 잠그고 고객을 잠근다. 소속이 아니면 404. 차량이 없으면 고객만 잠근다. */
    private CustomerRef lockCustomerWithVehicles(long shopId, long customerId) {
        // 일반 읽기를 먼저 하지 않는다(MySQL 스냅샷이 잠금 전 시점에 고정돼, 잠근 뒤 읽는 예약이 낡아 보일 수 있다).
        // 다른 정비소 고객이면 차량 조회가 비고 고객 잠금 조회가 404다.
        List<Vehicle> locked = vehicles.findForUpdateByShopIdAndCustomerIdOrderByIdAsc(shopId, customerId);
        Customer customer = lockOwnedCustomer(shopId, customerId);
        return toCustomerRef(customer, locked.stream().map(CustomerService::toVehicleRef).toList());
    }

    @Override
    @Transactional
    public CustomerRef lockCustomerForDeactivate(long shopId, long customerId) {
        CustomerRef ref = lockCustomerWithVehicles(shopId, customerId);
        requireTransition(ref.status() == CustomerStatus.ACTIVE);
        return ref;
    }

    @Override
    @Transactional
    public CustomerRef lockCustomerForActivate(long shopId, long customerId) {
        CustomerRef ref = lockCustomerWithVehicles(shopId, customerId);
        requireTransition(ref.status() == CustomerStatus.INACTIVE);
        return ref;
    }

    @Override
    @Transactional
    public CustomerRef lockCustomerForDelete(long shopId, long customerId) {
        CustomerRef ref = lockCustomerWithVehicles(shopId, customerId);
        requireTransition(ref.status() != CustomerStatus.ANONYMIZED);
        return ref;
    }

    @Override
    @Transactional
    public CustomerRef lockCustomerForContact(long shopId, long customerId) {
        Customer customer = lockOwnedCustomer(shopId, customerId);
        return toCustomerRef(customer, List.of());
    }

    @Override
    @Transactional
    public RetentionCandidate lockCustomerForAnonymize(long shopId, long customerId) {
        // 차량 → 고객 순으로 잠그는 것까지 43~45와 같다. 고객 등록일은 잠근 고객 행에서 읽는다.
        List<Vehicle> locked = vehicles.findForUpdateByShopIdAndCustomerIdOrderByIdAsc(shopId, customerId);
        Customer customer = lockOwnedCustomer(shopId, customerId);
        requireTransition(customer.getStatus() != CustomerStatus.ANONYMIZED);
        return new RetentionCandidate(customer.getId(), customer.getName(), customer.getCreatedAt().toLocalDate(),
            locked.stream().map(CustomerService::toVehicleRef).toList());
    }

    @Override
    @Transactional
    public LocalDateTime anonymizeCustomer(long shopId, long staffId, long customerId) {
        Customer customer = lockOwnedCustomer(shopId, customerId);
        boolean consentBefore = customer.isConsent();
        // 앱 Clock(ClockConfig)이 초 단위로 틱하므로 DB DATETIME에 저장한 값과 응답 값이 같다
        LocalDateTime now = LocalDateTime.now(clock);
        customer.anonymize(now);
        List<Vehicle> owned = vehicles.findByShopIdAndCustomerIdInOrderByIdAsc(shopId, List.of(customerId));
        owned.forEach(Vehicle::anonymizePlate);
        // 고객·차량은 한 트랜잭션이고, 한쪽이라도 실패하면 함께 취소된다 (D-82)
        customers.saveAndFlush(customer);
        vehicles.saveAllAndFlush(owned);
        if (consentBefore) { // 동의가 켜져 있었을 때만 철회 1행 (P2-B5)
            recordConsent(customer, staffId, ConsentSource.ANONYMIZE);
        }
        return now;
    }

    @Override
    @Transactional
    public VehicleRef lockVehicleForDeactivate(long shopId, long vehicleId) {
        Vehicle vehicle = findOwnedVehicle(shopId, vehicleId, true);
        Customer customer = lockOwnedCustomer(shopId, vehicle.getCustomerId());
        // 고객이 ACTIVE가 아니면 차량은 이미 비활성으로 보인다 (08 8.5)
        requireTransition(vehicle.isActive() && customer.getStatus() == CustomerStatus.ACTIVE);
        return toVehicleRef(vehicle);
    }

    @Override
    @Transactional
    public VehicleRef lockVehicleForActivate(long shopId, long vehicleId) {
        Vehicle vehicle = findOwnedVehicle(shopId, vehicleId, true);
        Customer customer = lockOwnedCustomer(shopId, vehicle.getCustomerId());
        requireTransition(!vehicle.isActive() && customer.getStatus() == CustomerStatus.ACTIVE);
        return toVehicleRef(vehicle);
    }

    private static void requireTransition(boolean allowed) {
        if (!allowed) {
            throw new BusinessException(ErrorCode.INVALID_STATUS_TRANSITION);
        }
    }

    @Override
    @Transactional
    public CustomerStatus deactivateCustomer(long shopId, long customerId) {
        Customer customer = lockOwnedCustomer(shopId, customerId);
        customer.deactivate();
        customers.saveAndFlush(customer);
        return customer.getStatus();
    }

    @Override
    @Transactional
    public CustomerStatus activateCustomer(long shopId, long customerId) {
        Customer customer = lockOwnedCustomer(shopId, customerId);
        customer.activate();
        customers.saveAndFlush(customer);
        return customer.getStatus();
    }

    @Override
    @Transactional
    public void deleteCustomerWithVehicles(long shopId, long customerId) {
        Customer customer = lockOwnedCustomer(shopId, customerId);
        customer.requireDeletable();
        vehicles.deleteAll(vehicles.findByShopIdAndCustomerIdInOrderByIdAsc(shopId, List.of(customerId)));
        vehicles.flush(); // 차량 → 고객 순 (복합 FK RESTRICT)
        // 동의 이력은 그 고객에 딸린 기록이라 고객과 함께 지운다(복합 FK RESTRICT, P2-B5). 이력은 삭제 가능 여부(45)를 막지 않는다
        consentHistories.deleteAll(consentHistories.findByShopIdAndCustomerIdOrderByChangedAtDescIdDesc(shopId, customerId));
        consentHistories.flush();
        customers.delete(customer);
        customers.flush();
    }

    @Override
    @Transactional
    public boolean deactivateVehicle(long shopId, long vehicleId) {
        Vehicle vehicle = findOwnedVehicle(shopId, vehicleId, true);
        vehicle.deactivate();
        vehicles.saveAndFlush(vehicle);
        return vehicle.isActive();
    }

    @Override
    @Transactional
    public boolean activateVehicle(long shopId, long vehicleId) {
        Vehicle vehicle = findOwnedVehicle(shopId, vehicleId, true);
        vehicle.activate();
        vehicles.saveAndFlush(vehicle);
        return vehicle.isActive();
    }

    /**
     * 방문·정비 기록 저장 때 차량의 연식·최근 주행거리를 반영한다 (규칙은 {@link CustomerWriter#applyVisit}).
     * 읽기 전용 클래스 설정을 덮어쓰고, 호출한 쪽(maintenance)의 트랜잭션에 참여한다.
     */
    @Override
    @Transactional
    public void applyVisit(long shopId, long vehicleId, Integer modelYear, Integer mileage) {
        applyVisit(shopId, vehicleId, modelYear, mileage, "vehicle.modelYear");
    }

    /** 연식 범위 오류의 필드 이름만 호출하는 API에 맞춘다 (규칙은 {@link CustomerWriter#applyVisit(long, long, Integer, Integer, String)}). */
    @Override
    @Transactional
    public void applyVisit(long shopId, long vehicleId, Integer modelYear, Integer mileage, String modelYearField) {
        Vehicle vehicle = findOwnedVehicle(shopId, vehicleId, true);
        // 하한 1980은 DTO @Min과 여기서 모두 확인, 상한은 등록·차량 추가와 같은 헬퍼
        if (modelYear != null && modelYear < MIN_MODEL_YEAR) {
            throw BusinessException.invalidField(modelYearField,
                MIN_MODEL_YEAR + "년부터 " + (LocalDate.now(clock).getYear() + 1) + "년까지 입력할 수 있습니다.");
        }
        checkModelYearUpperBound(modelYear, modelYearField);
        if (MileageRange.isOutOfRange(mileage)) {
            throw BusinessException.invalidField("mileage", "0 이상 2,000,000 이하로 입력해 주세요.");
        }
        vehicle.applyVisit(modelYear, mileage);
    }

    @Override
    public List<VehicleSummary> findConsentedVehicles(long shopId) {
        return vehicles.findConsentedSummaries(shopId);
    }

    // LIMIT: 1,000은 IN 목록이 너무 길어지지 않게 잡은 임의 값이다(문서 근거 없음). 한두 글자 검색어는 이 값을 넘기 쉽다.
    /** 차량번호 검색에 걸린 고객 id를 쿼리에 넣는 최대 개수. 넘으면 id 목록 대신 예전 쿼리를 쓴다. */
    private static final int PLATE_ID_LIST_LIMIT = 1_000;
    /** 어떤 고객과도 겹치지 않는 id(자동 증가 id는 1부터). 빈 목록을 IN에 넣지 않으려고 쓴다. */
    private static final long NO_CUSTOMER_ID = -1L;

    /** LIKE 특수문자({@code % _ !})를 {@code !}로 이스케이프해 검색어를 글자 그대로 찾는다. */
    private static String likePattern(String keyword) {
        return "%" + keyword.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }
}
