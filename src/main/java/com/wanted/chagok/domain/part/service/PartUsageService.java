package com.wanted.chagok.domain.part.service;

import com.wanted.chagok.domain.part.api.PartUsageInput;
import com.wanted.chagok.domain.part.api.PartUsageMode;
import com.wanted.chagok.domain.part.api.PartUsageReader;
import com.wanted.chagok.domain.part.api.PartUsageRef;
import com.wanted.chagok.domain.part.api.PartUsageWriter;
import com.wanted.chagok.domain.part.entity.MaintenancePartUsage;
import com.wanted.chagok.domain.part.entity.MovementType;
import com.wanted.chagok.domain.part.entity.Part;
import com.wanted.chagok.domain.part.entity.PartUnit;
import com.wanted.chagok.domain.part.entity.Quantity;
import com.wanted.chagok.domain.part.entity.StockMovement;
import com.wanted.chagok.domain.part.entity.UsageSource;
import com.wanted.chagok.domain.part.repository.MaintenancePartUsageRepository;
import com.wanted.chagok.domain.part.repository.PartRepository;
import com.wanted.chagok.domain.part.repository.StockMovementRepository;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.global.response.ApiResponse.FieldErrorDetail;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * P2-E4 2차: 방문에 쓴 부품(API 12 {@code parts}·83·84, chagok-docs#335 계약 3·4장, chagok-backend#235)을 정하고
 * {@code STOCK} 사용분만큼 재고를 맞춘다. {@code maintenance}는 {@code part.api}({@link PartUsageWriter}·{@link PartUsageReader})로만 부른다.
 *
 * <ul>
 *   <li>차이만 이동으로 남긴다: 이전 목록과 {@code STOCK} 수량을 비교해 늘어난 만큼 쓰고(음수 증감), 줄어든 만큼 되돌린다(양수 증감).
 *       같은 요청을 다시 보내면 차이가 0이라 이동도 현재고 변화도 없다(멱등).</li>
 *   <li>{@code EXTERNAL}·{@code CUSTOMER} 줄은 기록만 남기고 현재고를 바꾸지 않는다.</li>
 *   <li>부품 행은 {@code partId} 오름차순으로 잠가 읽는다(교착 방지, 동시에 두 출고가 와도 음수 없음).
 *       현재고·마지막 사용 시각은 {@code version}을 올리지 않는 벌크 갱신으로 반영한다(확정값 4).</li>
 *   <li>마지막 사용 시각({@code lastUsedAt})은 정비 사용으로 현재고가 <b>줄 때만</b> 지금으로 바꾼다(되돌림은 그대로).</li>
 * </ul>
 */
@Service
public class PartUsageService implements PartUsageWriter, PartUsageReader {

    static final String SOURCE_MESSAGE = "출처를 골라 주세요.";
    static final String DUPLICATE_MESSAGE = "같은 부품을 두 번 넣을 수 없습니다.";
    static final String INACTIVE_MESSAGE = "사용 안 함 부품은 새로 쓸 수 없습니다.";

    private final PartRepository partRepository;
    private final StockMovementRepository movementRepository;
    private final MaintenancePartUsageRepository usageRepository;
    private final Clock clock;

    public PartUsageService(PartRepository partRepository, StockMovementRepository movementRepository,
                            MaintenancePartUsageRepository usageRepository, Clock clock) {
        this.partRepository = partRepository;
        this.movementRepository = movementRepository;
        this.usageRepository = usageRepository;
        this.clock = clock;
    }

    @Override
    public void requireUsageFormat(List<PartUsageInput> usages) {
        parse(usages == null ? List.of() : usages);
    }

    @Override
    @Transactional
    public List<PartUsageRef> replaceUsage(long shopId, long staffId, long vehicleId, String visitKey,
                                           List<PartUsageInput> usages, PartUsageMode mode) {
        List<Parsed> inputs = parse(usages == null ? List.of() : usages);
        // 새 방문(12)에는 지금 목록이 없으니 읽지 않는다. 84는 호출한 쪽이 방문 행을 잠근 뒤 이 트랜잭션의 첫 일반 읽기로 읽는다 —
        // 그래야 스냅샷이 잠금 이후라 먼저 끝난 같은 방문의 84를 본다(MaintenanceService#replaceVisitParts). 잠금 읽기로 읽지 않는 것은
        // 비어 있는 범위에 갭 잠금이 걸려 다른 방문의 첫 사용 저장끼리 교착하는 것을 피하려는 것이다.
        Map<Long, MaintenancePartUsage> existing = new HashMap<>();
        if (mode == PartUsageMode.VISIT_EDIT) {
            for (MaintenancePartUsage u : usageRepository.findByShopIdAndVisitKeyOrderByPartIdAsc(shopId, visitKey)) {
                existing.put(u.getPartId(), u);
            }
        }
        Map<Long, Parsed> byPart = new HashMap<>();
        inputs.forEach(in -> byPart.put(in.partId(), in));

        // 새 목록과 지금 목록의 부품을 모두, id 오름차순으로 잠가 읽는다(되돌릴 부품도 잠가야 현재고가 틀리지 않는다)
        TreeSet<Long> ids = new TreeSet<>(byPart.keySet());
        ids.addAll(existing.keySet());
        if (ids.isEmpty()) {
            return List.of();
        }
        Map<Long, Part> parts = new HashMap<>();
        for (Part p : partRepository.findByShopIdAndIdInOrderByIdAsc(shopId, ids)) {
            parts.put(p.getId(), p);
        }
        for (Parsed in : inputs) {
            if (!parts.containsKey(in.partId())) {
                throw new BusinessException(ErrorCode.NOT_FOUND); // 없는 부품·다른 정비소 부품은 같은 404 (X)
            }
        }
        requireUnitFormat(inputs, parts);
        requireNoNewUseOfInactive(inputs, existing, parts);

        LocalDateTime now = LocalDateTime.now(clock);
        MovementType type = mode == PartUsageMode.VISIT_SAVE ? MovementType.MAINTENANCE_OUT : MovementType.MAINTENANCE_CORRECTION;
        for (long partId : ids) {
            Part part = parts.get(partId);
            MaintenancePartUsage old = existing.get(partId);
            Parsed in = byPart.get(partId);

            BigDecimal oldStock = old != null && old.getSource().changesStock() ? old.getQuantity() : BigDecimal.ZERO;
            BigDecimal newStock = in != null && in.source().changesStock() ? in.quantity() : BigDecimal.ZERO;
            BigDecimal stockDelta = oldStock.subtract(newStock); // 음수 = 더 씀, 양수 = 되돌림
            if (stockDelta.signum() != 0) {
                BigDecimal before = part.getCurrentQuantity();
                BigDecimal after = part.quantityAfterUsage(stockDelta);
                partRepository.applyUsage(shopId, partId, after, stockDelta.signum() < 0 ? now : part.getLastUsedAt(), now);
                movementRepository.save(StockMovement.maintenance(shopId, partId, type, before, after, staffId, vehicleId,
                    visitKey));
            }

            if (in == null) {
                usageRepository.delete(old);
            } else if (old == null) {
                usageRepository.save(MaintenancePartUsage.of(shopId, vehicleId, visitKey, partId, in.quantity(), in.source()));
            } else if (old.getQuantity().compareTo(in.quantity()) != 0 || old.getSource() != in.source()) {
                old.change(in.quantity(), in.source());
            }
        }
        return inputs.stream()
            .sorted((a, b) -> Long.compare(a.partId(), b.partId()))
            .map(in -> toRef(parts.get(in.partId()), in.quantity(), in.source()))
            .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<PartUsageRef> findUsage(long shopId, String visitKey) {
        List<MaintenancePartUsage> rows = usageRepository.findByShopIdAndVisitKeyOrderByPartIdAsc(shopId, visitKey);
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<Long, Part> parts = new HashMap<>();
        for (Part p : partRepository.findByShopIdAndIdIn(shopId, rows.stream().map(MaintenancePartUsage::getPartId).toList())) {
            parts.put(p.getId(), p);
        }
        return rows.stream().map(u -> toRef(parts.get(u.getPartId()), u.getQuantity(), u.getSource())).toList();
    }

    /** 단위와 무관한 형식(출처 값·수량 양수·소수 둘째 자리·상한·같은 partId 중복). 틀린 칸은 모아서 한 번에 알린다. */
    private static List<Parsed> parse(List<PartUsageInput> inputs) {
        List<FieldErrorDetail> errors = new ArrayList<>();
        List<Parsed> parsed = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (int i = 0; i < inputs.size(); i++) {
            PartUsageInput in = inputs.get(i);
            String at = "parts[" + i + "].";
            boolean ok = true;
            if (in.partId() == null) {
                errors.add(new FieldErrorDetail(at + "partId", Quantity.REQUIRED));
                ok = false;
            } else if (!seen.add(in.partId())) {
                errors.add(new FieldErrorDetail(at + "partId", DUPLICATE_MESSAGE));
                ok = false;
            }
            UsageSource source = UsageSource.parse(in.source());
            if (source == null) {
                errors.add(new FieldErrorDetail(at + "source", SOURCE_MESSAGE));
                ok = false;
            }
            // 부품을 아직 모르므로 단위와 무관한 검사만(L 규칙). EA 정수 여부는 부품을 읽은 뒤 본다 (08 0.1 형식 → 소유)
            String reason = Quantity.error(in.quantity(), PartUnit.L, true);
            if (reason != null) {
                errors.add(new FieldErrorDetail(at + "quantity", reason));
                ok = false;
            }
            if (ok) {
                parsed.add(new Parsed(i, in.partId(), in.quantity(), source));
            }
        }
        if (!errors.isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, errors, null, null);
        }
        return parsed;
    }

    /** 부품을 읽은 뒤의 단위 검사: EA는 정수만(400 {@code parts[i].quantity}). */
    private static void requireUnitFormat(List<Parsed> inputs, Map<Long, Part> parts) {
        List<FieldErrorDetail> errors = new ArrayList<>();
        for (Parsed in : inputs) {
            String reason = Quantity.error(in.quantity(), parts.get(in.partId()).getUnit(), true);
            if (reason != null) {
                errors.add(new FieldErrorDetail("parts[" + in.index() + "].quantity", reason));
            }
        }
        if (!errors.isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, errors, null, null);
        }
    }

    /**
     * 사용 안 함 부품은 새로 쓸 수 없다(400): 새 줄이거나 수량·출처가 바뀐 줄. 이미 남은 줄을 그대로 두거나 지우는 것은 통과한다
     * (계약 3장 「이미 남은 사용 기록은 그대로 둔다」, chagok-docs#335 2차 계획 댓글 제안 2).
     */
    private static void requireNoNewUseOfInactive(List<Parsed> inputs, Map<Long, MaintenancePartUsage> existing,
                                                  Map<Long, Part> parts) {
        List<FieldErrorDetail> errors = new ArrayList<>();
        for (Parsed in : inputs) {
            if (parts.get(in.partId()).isActive()) {
                continue;
            }
            MaintenancePartUsage old = existing.get(in.partId());
            boolean unchanged = old != null && old.getQuantity().compareTo(in.quantity()) == 0 && old.getSource() == in.source();
            if (!unchanged) {
                errors.add(new FieldErrorDetail("parts[" + in.index() + "].partId", INACTIVE_MESSAGE));
            }
        }
        if (!errors.isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, errors, null, null);
        }
    }

    private static PartUsageRef toRef(Part part, BigDecimal quantity, UsageSource source) {
        return new PartUsageRef(part.getId(), part.getPartNo(), part.getName(), part.getUnit().name(), Quantity.plain(quantity),
            source.name());
    }

    /** 형식 검사를 통과한 입력 한 줄. {@code index}는 요청의 순서(오류 칸 이름용) */
    private record Parsed(int index, long partId, BigDecimal quantity, UsageSource source) {
    }
}
