package com.wanted.chagok.domain.part.entity;

import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

/**
 * {@code part} 표 (V8, chagok-docs#335 계약 1장): 정비소 부품 마스터 + 현재고. 금액 칼럼은 없다(#315 ② 제외, D-98).
 *
 * <p>현재고는 입출고({@link #move})로만 바뀌고 그때마다 {@link StockMovement}가 한 줄 남는다(서비스가 함께 저장). 사람이 바꾸는 것
 * (78 정보 수정·79·80 사용 안 함/다시 쓰기·81 입출고)은 {@code @Version}을 올린다(확정값 4). 재고 상태는 저장하지 않고
 * {@link #stockStatus()}로 계산한다. 삭제는 없다 — 사용 안 함(79)만.
 *
 * <p>{@code @DynamicUpdate}: UPDATE에 바뀐 칼럼만 쓴다. 정비 사용 차감(2차)은 version을 올리지 않으므로, 78·79·80이 읽은 뒤 차감이 먼저
 * 커밋돼도 옛 {@code current_quantity}로 덮어써 차감이 사라지지 않게 한다({@code Staff}·{@code Shop}과 같은 방식, chagok-backend#247 리뷰).
 * 2차의 정비 차감·보정(12·84)은 벌크 갱신({@code PartRepository#applyUsage})이라 이 전제를 그대로 쓴다.
 */
@Entity
@DynamicUpdate
@Table(name = "part")
@EntityListeners(AuditingEntityListener.class)
public class Part {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "shop_id", nullable = false, updatable = false)
    private Long shopId;

    @Column(name = "part_no", nullable = false, length = 40)
    private String partNo;

    @Column(name = "name", nullable = false, length = 50)
    private String name;

    // validate가 MySQL enum 타입을 기대해 실패하는 것을 막으려 VARCHAR로 고정한다 (07 6.2)
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "category", nullable = false, length = 20)
    private PartCategory category;

    @Column(name = "manufacturer", length = 50)
    private String manufacturer;

    @Column(name = "spec", length = 100)
    private String spec;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "unit", nullable = false, updatable = false, length = 5)
    private PartUnit unit;

    @Column(name = "current_quantity", nullable = false, precision = 10, scale = 2)
    private BigDecimal currentQuantity;

    @Column(name = "safety_quantity", nullable = false, precision = 10, scale = 2)
    private BigDecimal safetyQuantity;

    @Column(name = "location", length = 50)
    private String location;

    @Column(name = "supplier_name", length = 50)
    private String supplierName;

    @Column(name = "last_in_at")
    private LocalDateTime lastInAt;

    @Column(name = "last_used_at")
    private LocalDateTime lastUsedAt;

    @Column(name = "active", nullable = false)
    private boolean active = true;

    @Version
    @Column(name = "version", nullable = false)
    private Integer version;

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @LastModifiedDate
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    protected Part() {
    }

    /** 부품 등록(77). 칸 검사·품번 중복 확인은 서비스가 먼저 했다는 전제다. 최초 재고가 0보다 크면 등록 시각을 마지막 입고로 둔다(빈칸 확정 10). */
    public static Part register(long shopId, PartInfo info, PartUnit unit, BigDecimal initialQuantity, LocalDateTime now) {
        Part part = new Part();
        part.shopId = shopId;
        part.unit = unit;
        part.apply(info);
        part.currentQuantity = initialQuantity;
        part.lastInAt = initialQuantity.signum() > 0 ? now : null;
        return part;
    }

    /** 요청 {@code version}이 DB 값과 같은지 서버가 직접 비교한다. 다르면 409 {@code CONCURRENT_MODIFICATION} (POL-129). */
    public void requireVersion(int expectedVersion) {
        if (version == null || version != expectedVersion) {
            throw new BusinessException(ErrorCode.CONCURRENT_MODIFICATION);
        }
    }

    /** 정보 수정(78). 값은 서비스가 「보내지 않음·null = 그대로, "" = 비움」을 풀어 넘긴다(빈칸 확정 8). 단위·현재고는 바꾸지 않는다. */
    public void changeInfo(PartInfo info) {
        apply(info);
    }

    private void apply(PartInfo info) {
        this.partNo = info.partNo();
        this.name = info.name();
        this.category = info.category();
        this.manufacturer = info.manufacturer();
        this.spec = info.spec();
        this.safetyQuantity = info.safetyQuantity();
        this.location = info.location();
        this.supplierName = info.supplierName();
    }

    /** 사용 안 함(79)·다시 쓰기(80). 이미 그 상태면 409 {@code INVALID_STATUS_TRANSITION}(빈칸 확정 9, 0.3 43~47·50 선례). */
    public void changeActive(boolean nextActive) {
        if (active == nextActive) {
            throw new BusinessException(ErrorCode.INVALID_STATUS_TRANSITION);
        }
        this.active = nextActive;
    }

    /**
     * 사람이 남기는 입출고(81) 한 건을 현재고에 반영하고 바뀌기 전 수량을 돌려준다. 확인 순서(계약 4장·확정값 5·6):
     * 사용 안 함 부품에 들이는 유형 → 409 {@code INVALID_STATUS_TRANSITION}, 0 아래 → 409 {@code INSUFFICIENT_STOCK}({@code details}),
     * 99,999.99 초과 → 400 {@code quantity}. 수량 형식(단위·양수)은 서비스가 먼저 봤다.
     *
     * @param quantity 늘림·줄임 유형은 증감의 크기, 실사 조정은 센 수량
     */
    public BigDecimal move(MovementType type, BigDecimal quantity, LocalDateTime now) {
        if (!active && type.sign() == MovementType.Sign.IN) {
            throw new BusinessException(ErrorCode.INVALID_STATUS_TRANSITION);
        }
        BigDecimal before = currentQuantity;
        BigDecimal after = switch (type.sign()) {
            case IN -> before.add(quantity);
            case OUT -> before.subtract(quantity);
            case COUNT -> quantity;
        };
        if (after.signum() < 0) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("partId", id);
            details.put("available", Quantity.plain(before));
            throw new BusinessException(ErrorCode.INSUFFICIENT_STOCK, details);
        }
        if (after.compareTo(Quantity.MAX) > 0) {
            throw BusinessException.invalidField("quantity", "현재고와 합쳐 99,999.99를 넘을 수 없습니다.");
        }
        this.currentQuantity = after;
        if (type.updatesLastIn()) {
            this.lastInAt = now;
        }
        return before;
    }

    /**
     * 정비 사용(12·84)으로 현재고가 {@code stockDelta}만큼 바뀐 뒤의 수량을 돌려준다(음수 = 씀, 양수 = 되돌림). 이 엔티티는 바꾸지
     * 않는다 — 정비 차감·보정은 {@code version}을 올리지 않는 벌크 갱신({@code PartRepository#applyUsage})으로 반영하고
     * 행 잠금으로만 순서를 지킨다(확정값 4). 0 아래 → 409 {@code INSUFFICIENT_STOCK}({@code details}), 99,999.99 초과 → 400.
     */
    public BigDecimal quantityAfterUsage(BigDecimal stockDelta) {
        BigDecimal after = currentQuantity.add(stockDelta);
        if (after.signum() < 0) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("partId", id);
            details.put("available", Quantity.plain(currentQuantity));
            throw new BusinessException(ErrorCode.INSUFFICIENT_STOCK, details);
        }
        if (after.compareTo(Quantity.MAX) > 0) {
            throw BusinessException.invalidField("parts", "현재고와 합쳐 99,999.99를 넘을 수 없습니다.");
        }
        return after;
    }

    public StockStatus stockStatus() {
        return StockStatus.of(currentQuantity, safetyQuantity);
    }

    public Long getId() {
        return id;
    }

    public Long getShopId() {
        return shopId;
    }

    public String getPartNo() {
        return partNo;
    }

    public String getName() {
        return name;
    }

    public PartCategory getCategory() {
        return category;
    }

    public String getManufacturer() {
        return manufacturer;
    }

    public String getSpec() {
        return spec;
    }

    public PartUnit getUnit() {
        return unit;
    }

    public BigDecimal getCurrentQuantity() {
        return currentQuantity;
    }

    public BigDecimal getSafetyQuantity() {
        return safetyQuantity;
    }

    public String getLocation() {
        return location;
    }

    public String getSupplierName() {
        return supplierName;
    }

    public LocalDateTime getLastInAt() {
        return lastInAt;
    }

    public LocalDateTime getLastUsedAt() {
        return lastUsedAt;
    }

    public boolean isActive() {
        return active;
    }

    public Integer getVersion() {
        return version;
    }

    /** 사람이 고치는 칸 묶음(77·78). 선택 칸의 null = 값 없음 */
    public record PartInfo(String partNo, String name, PartCategory category, String manufacturer, String spec,
                           BigDecimal safetyQuantity, String location, String supplierName) {
    }
}
