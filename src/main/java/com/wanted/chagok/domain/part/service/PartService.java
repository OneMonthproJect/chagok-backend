package com.wanted.chagok.domain.part.service;

import com.wanted.chagok.domain.account.api.StaffReader;
import com.wanted.chagok.domain.customer.api.CustomerReader;
import com.wanted.chagok.domain.customer.api.VehicleSummary;
import com.wanted.chagok.domain.part.dto.MovementCreateRequest;
import com.wanted.chagok.domain.part.dto.MovementCreatedResponse;
import com.wanted.chagok.domain.part.dto.MovementResponse;
import com.wanted.chagok.domain.part.dto.PartCreateRequest;
import com.wanted.chagok.domain.part.dto.PartPageResponse;
import com.wanted.chagok.domain.part.dto.PartResponse;
import com.wanted.chagok.domain.part.dto.PartUpdateRequest;
import com.wanted.chagok.domain.part.entity.MovementType;
import com.wanted.chagok.domain.part.entity.Part;
import com.wanted.chagok.domain.part.entity.Part.PartInfo;
import com.wanted.chagok.domain.part.entity.PartCategory;
import com.wanted.chagok.domain.part.entity.PartUnit;
import com.wanted.chagok.domain.part.entity.Quantity;
import com.wanted.chagok.domain.part.entity.StockMovement;
import com.wanted.chagok.domain.part.entity.StockStatus;
import com.wanted.chagok.domain.part.repository.PartRepository;
import com.wanted.chagok.domain.part.repository.StockMovementRepository;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.global.response.ApiResponse.FieldErrorDetail;
import com.wanted.chagok.global.validation.QueryDateRange;
import com.wanted.chagok.global.web.PageLimit;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * P2-E4 재고 1단계 API 75~82 (chagok-docs#335 계약 issuecomment-7396500191, 빈칸 확정 issuecomment-7397530498, chagok-backend#235).
 *
 * <p>확인 순서(08 0.1, 계약 4장): 400 형식 → 404 소유(다른 정비소의 {@code partId}도 같은 404, X) → 409 {@code CONCURRENT_MODIFICATION}
 * → 409 상태 → 409 {@code INSUFFICIENT_STOCK}·400 상한(현재고를 알아야 판정, 확정값 6). 형식 검사는 칸 오류를 모아 한 번에 돌려준다.
 * 수량의 정수 여부는 단위를 알아야 하므로 부품을 먼저 (잠가) 읽고, 없으면 단위와 무관한 검사만 한 뒤 404로 간다.
 *
 * <p>역할(77~81 사장만)은 {@code SecurityConfig}가 한 곳에서 막는다. 다른 도메인은 {@code account.api}(이력의 직원 이름)만 부른다.
 * 자동 발주·자동 재고 조정은 없다 — 수량은 사람이 남긴 입출고와 정비 사용(2차)으로만 바뀐다.
 */
@Service
public class PartService {

    static final String CATEGORY_MESSAGE = "분류를 골라 주세요.";
    static final String UNIT_MESSAGE = "단위를 골라 주세요.";
    static final String TYPE_MESSAGE = "입출고 유형을 골라 주세요.";
    static final String STOCK_MESSAGE = "재고 상태를 골라 주세요.";
    static final String FIXED_MESSAGE = "바꿀 수 없는 칸입니다.";
    static final String NOTHING_TO_CHANGE = "바꿀 값을 하나 이상 보내야 합니다.";
    static final int Q_MAX = 50;

    private final PartRepository partRepository;
    private final StockMovementRepository movementRepository;
    private final StaffReader staffReader;
    private final CustomerReader customerReader;
    private final Clock clock;
    private final EntityManager entityManager;

    public PartService(PartRepository partRepository, StockMovementRepository movementRepository, StaffReader staffReader,
                       CustomerReader customerReader, Clock clock, EntityManager entityManager) {
        this.partRepository = partRepository;
        this.movementRepository = movementRepository;
        this.staffReader = staffReader;
        this.customerReader = customerReader;
        this.clock = clock;
        this.entityManager = entityManager;
    }

    /** 75 부품 목록 (사장·정비사). 이름 → id 오름차순. 범위 밖 쪽은 빈 {@code items}(1단계, E5 규약 미적용). */
    @Transactional(readOnly = true)
    public PartPageResponse<PartResponse> list(long shopId, String q, String category, String stock, Boolean active,
                                               Integer page, Integer size) {
        PageLimit limit = PageLimit.of(page, size);
        Errors errors = new Errors();
        String keyword = q == null ? "" : q.strip();
        if (keyword.length() > Q_MAX) {
            errors.add("q", tooLong(Q_MAX));
        }
        PartCategory categoryValue = null;
        if (category != null && !category.isEmpty()) {
            categoryValue = PartCategory.parse(category);
            if (categoryValue == null) {
                errors.add("category", CATEGORY_MESSAGE);
            }
        }
        StockStatus stockValue = null;
        if (stock != null && !stock.isEmpty()) {
            stockValue = StockStatus.parse(stock);
            if (stockValue == null) {
                errors.add("stock", STOCK_MESSAGE);
            }
        }
        errors.throwIfAny();
        String pattern = keyword.isEmpty() ? null : likePattern(keyword);
        Page<Part> result = partRepository.search(shopId, active == null || active, categoryValue, pattern,
            stockValue == null ? null : stockValue.name(), PageRequest.of(limit.page(), limit.size()));
        return new PartPageResponse<>(result.getContent().stream().map(PartResponse::from).toList(), limit.page(),
            limit.size(), result.getTotalElements(), result.getTotalPages());
    }

    /** 76 부품 상세 (사장·정비사) */
    @Transactional(readOnly = true)
    public PartResponse get(long shopId, long partId) {
        return PartResponse.from(getOwned(shopId, partId));
    }

    /** 77 부품 등록 (사장). 최초 재고를 {@code INITIAL} 이동 한 줄로 남긴다(0이어도 남김 — 이력의 시작). */
    @Transactional
    public PartResponse create(long shopId, long staffId, PartCreateRequest request) {
        Errors errors = new Errors();
        String partNo = errors.required("partNo", request.partNo(), 40);
        String name = errors.required("name", request.name(), 50);
        PartCategory category = PartCategory.parse(request.category());
        if (category == null) {
            errors.add("category", CATEGORY_MESSAGE);
        }
        String manufacturer = errors.optional("manufacturer", request.manufacturer(), 50);
        String spec = errors.optional("spec", request.spec(), 100);
        String location = errors.optional("location", request.location(), 50);
        String supplierName = errors.optional("supplierName", request.supplierName(), 50);
        PartUnit unit = PartUnit.parse(request.unit());
        if (unit == null) {
            errors.add("unit", UNIT_MESSAGE);
        }
        PartUnit checkUnit = unit == null ? PartUnit.L : unit;
        errors.quantity("initialQuantity", request.initialQuantity(), checkUnit, false);
        errors.quantity("safetyQuantity", request.safetyQuantity(), checkUnit, false);
        errors.throwIfAny();
        requirePartNoFree(shopId, partNo, null);

        LocalDateTime now = LocalDateTime.now(clock);
        Part part = Part.register(shopId, new PartInfo(partNo, name, category, manufacturer, spec, request.safetyQuantity(),
            location, supplierName), unit, request.initialQuantity(), now);
        Part saved = saveCatchingDuplicate(part);
        movementRepository.save(StockMovement.manual(shopId, saved.getId(), MovementType.INITIAL, BigDecimal.ZERO,
            request.initialQuantity(), staffId, null));
        return PartResponse.from(saved);
    }

    /**
     * 78 부품 정보 수정 (사장). 보낸 칸만, 선택 칸 {@code ""} = 비움(빈칸 확정 8). 사용 안 함 부품도 고칠 수 있다(빈칸 확정 17).
     * 바꿀 칸이 하나도 없으면 400 {@code body}(27 선례). 값이 모두 지금과 같으면 UPDATE가 없어 {@code version}이 오르지 않는다(chagok-docs#352 ❓1).
     */
    @Transactional
    public PartResponse update(long shopId, long partId, PartUpdateRequest request) {
        if (request.isEmpty()) {
            throw BusinessException.invalidField("body", NOTHING_TO_CHANGE);
        }
        Optional<Part> found = partRepository.findByIdAndShopId(partId, shopId);
        PartUnit checkUnit = found.map(Part::getUnit).orElse(PartUnit.L);
        Errors errors = new Errors();
        if (request.unit() != null) {
            errors.add("unit", FIXED_MESSAGE);
        }
        if (request.initialQuantity() != null) {
            errors.add("initialQuantity", FIXED_MESSAGE);
        }
        String partNo = request.partNo() == null ? null : errors.required("partNo", request.partNo(), 40);
        String name = request.name() == null ? null : errors.required("name", request.name(), 50);
        PartCategory category = null;
        if (request.category() != null) {
            category = PartCategory.parse(request.category());
            if (category == null) {
                errors.add("category", CATEGORY_MESSAGE);
            }
        }
        String manufacturer = errors.optional("manufacturer", request.manufacturer(), 50);
        String spec = errors.optional("spec", request.spec(), 100);
        String location = errors.optional("location", request.location(), 50);
        String supplierName = errors.optional("supplierName", request.supplierName(), 50);
        if (request.safetyQuantity() != null) {
            errors.quantity("safetyQuantity", request.safetyQuantity(), checkUnit, false);
        }
        errors.throwIfAny();
        Part part = found.orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        part.requireVersion(request.version());
        if (partNo != null) {
            requirePartNoFree(shopId, partNo, partId);
        }

        part.changeInfo(new PartInfo(
            partNo != null ? partNo : part.getPartNo(),
            name != null ? name : part.getName(),
            category != null ? category : part.getCategory(),
            request.manufacturer() != null ? manufacturer : part.getManufacturer(),
            request.spec() != null ? spec : part.getSpec(),
            request.safetyQuantity() != null ? request.safetyQuantity() : part.getSafetyQuantity(),
            request.location() != null ? location : part.getLocation(),
            request.supplierName() != null ? supplierName : part.getSupplierName()));
        return PartResponse.from(saveCatchingDuplicate(part));
    }

    /** 79 사용 안 함 · 80 다시 쓰기 (사장). 삭제 API는 없다. */
    @Transactional
    public PartResponse changeActive(long shopId, long partId, boolean active, int version) {
        Part part = getOwned(shopId, partId);
        part.requireVersion(version);
        part.changeActive(active);
        partRepository.flush();
        return PartResponse.from(part);
    }

    /** 81 입출고 (사장). 부품 행을 잠근 뒤 바꾼다(동시 출고에도 음수 없음, 계약 3장). */
    @Transactional
    public MovementCreatedResponse move(long shopId, long staffId, long partId, MovementCreateRequest request) {
        Optional<Part> found = partRepository.findForUpdate(partId, shopId);
        PartUnit checkUnit = found.map(Part::getUnit).orElse(PartUnit.L);
        Errors errors = new Errors();
        MovementType type = MovementType.parseManual(request.type());
        if (type == null) {
            errors.add("type", TYPE_MESSAGE);
        } else {
            errors.quantity("quantity", request.quantity(), checkUnit, type != MovementType.STOCKTAKE);
        }
        String memo = errors.optional("memo", request.memo(), 200);
        errors.throwIfAny();
        Part part = found.orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        part.requireVersion(request.version());

        BigDecimal before = part.move(type, request.quantity(), LocalDateTime.now(clock));
        if (before.compareTo(part.getCurrentQuantity()) == 0) {
            // 현재고와 같은 실사 조정(증감 0)도 사람이 남긴 변경이라 version을 올린다(빈칸 확정 14 — 같은 요청을 두 번 보내면 409).
            // 값이 그대로면 Hibernate가 UPDATE를 하지 않아 @Version이 오르지 않으므로, version 확인 뒤 여기서 직접 올리고 다시 읽는다
            partRepository.bumpVersion(partId, shopId);
            entityManager.refresh(part);
        }
        partRepository.flush();
        StockMovement movement = movementRepository.save(StockMovement.manual(shopId, partId, type, before,
            part.getCurrentQuantity(), staffId, memo));
        String staffName = staffReader.findNames(shopId, List.of(staffId)).get(staffId);
        return new MovementCreatedResponse(PartResponse.from(part), MovementResponse.from(movement, staffName));
    }

    /** 82 이동 이력 (사장·정비사). 최신순 → id 내림차순. {@code from}·{@code to}는 기록한 날짜 기준, 양 끝 포함. */
    @Transactional(readOnly = true)
    public PartPageResponse<MovementResponse> history(long shopId, long partId, LocalDate from, LocalDate to,
                                                      Integer page, Integer size) {
        PageLimit limit = PageLimit.of(page, size);
        QueryDateRange.require("from", from);
        QueryDateRange.require("to", to);
        if (from != null && to != null && from.isAfter(to)) {
            throw BusinessException.invalidField("from", "시작일은 종료일보다 늦을 수 없습니다.");
        }
        getOwned(shopId, partId);
        Page<StockMovement> result = movementRepository.findHistory(shopId, partId,
            from == null ? null : from.atStartOfDay(), to == null ? null : to.plusDays(1).atStartOfDay(),
            PageRequest.of(limit.page(), limit.size()));
        Map<Long, String> names = staffReader.findNames(shopId,
            result.getContent().stream().map(StockMovement::getStaffId).distinct().toList());
        // 정비 사용 이동(12 parts·84)에는 차량 번호를 붙인다 — customer.api로 한꺼번에 조회(N+1 방지, 연락처는 쓰지 않는다)
        List<Long> vehicleIds = result.getContent().stream().map(StockMovement::getVehicleId).filter(java.util.Objects::nonNull)
            .distinct().toList();
        Map<Long, VehicleSummary> vehicles = vehicleIds.isEmpty() ? Map.of() : customerReader.findVehicleSummaries(shopId, vehicleIds);
        List<MovementResponse> items = result.getContent().stream()
            .map(m -> MovementResponse.from(m, names.get(m.getStaffId()),
                m.getVehicleId() == null || !vehicles.containsKey(m.getVehicleId()) ? null
                    : vehicles.get(m.getVehicleId()).plateNumber()))
            .toList();
        return new PartPageResponse<>(items, limit.page(), limit.size(), result.getTotalElements(), result.getTotalPages());
    }

    /** 정비소 소속 확인 한 곳 (CONVENTIONS 4장). 없거나 다른 정비소 부품이면 같은 404. */
    private Part getOwned(long shopId, long partId) {
        return partRepository.findByIdAndShopId(partId, shopId)
            .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
    }

    private void requirePartNoFree(long shopId, String partNo, Long exceptId) {
        if (partRepository.existsPartNo(shopId, partNo, exceptId)) {
            throw new BusinessException(ErrorCode.CONFLICT);
        }
    }

    /** 같은 품번이 동시에 들어와 {@code uk_part_shop_id_part_no}에 걸리면 409 {@code CONFLICT}(사용자가 고칠 수 있는 유일 제약, 08 0.3). */
    private Part saveCatchingDuplicate(Part part) {
        try {
            return partRepository.saveAndFlush(part);
        } catch (DataIntegrityViolationException e) {
            String message = String.valueOf(e.getMostSpecificCause().getMessage()).toLowerCase(Locale.ROOT);
            if (message.contains("uk_part_shop_id_part_no")) {
                throw new BusinessException(ErrorCode.CONFLICT, e);
            }
            throw e;
        }
    }

    /** 검색어 → {@code %…%}(소문자, {@code !}·{@code %}·{@code _} 이스케이프 — 고객 검색과 같은 방식) */
    static String likePattern(String keyword) {
        String lower = keyword.toLowerCase(Locale.ROOT);
        return "%" + lower.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }

    static String tooLong(int max) {
        return max + "자 이하로 입력해 주세요.";
    }

    /** 칸 오류를 모아 한 번에 400 {@code INVALID_INPUT}으로 던진다 (08 0.2 {@code fieldErrors}). */
    private static final class Errors {
        private final List<FieldErrorDetail> list = new ArrayList<>();

        void add(String field, String reason) {
            list.add(new FieldErrorDetail(field, reason));
        }

        /** 필수 글자 칸: 앞뒤 공백을 지운 값. 비었거나 길면 오류를 남기고 null */
        String required(String field, String value, int max) {
            String text = value == null ? "" : value.strip();
            if (text.isEmpty()) {
                add(field, Quantity.REQUIRED);
                return null;
            }
            if (text.length() > max) {
                add(field, tooLong(max));
                return null;
            }
            return text;
        }

        /** 선택 글자 칸: 앞뒤 공백을 지운 값, 비면 null. 길면 오류를 남긴다 */
        String optional(String field, String value, int max) {
            if (value == null) {
                return null;
            }
            String text = value.strip();
            if (text.length() > max) {
                add(field, tooLong(max));
                return null;
            }
            return text.isEmpty() ? null : text;
        }

        void quantity(String field, BigDecimal value, PartUnit unit, boolean positive) {
            String reason = Quantity.error(value, unit, positive);
            if (reason != null) {
                add(field, reason);
            }
        }

        void throwIfAny() {
            if (!list.isEmpty()) {
                throw new BusinessException(ErrorCode.INVALID_INPUT, list, null, null);
            }
        }
    }
}
