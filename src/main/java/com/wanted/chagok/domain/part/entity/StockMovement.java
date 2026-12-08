package com.wanted.chagok.domain.part.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

/**
 * {@code stock_movement} 표 (V8, chagok-docs#335 계약 1장): 재고 이동 이력. 추가만 하고 고치거나 지우지 않아 setter가 없고
 * 모든 칼럼이 {@code updatable = false}다. 후 = 전 + 증감은 표의 CHECK도 지킨다.
 *
 * <p>부품은 ID로만 가진다(같은 도메인이지만 이력은 추가만 해서 연관이 필요 없다). 기록한 계정은 토큰의 계정. 차량·방문은 정비 사용(2차)만 채운다.
 */
@Entity
@Table(name = "stock_movement")
@EntityListeners(AuditingEntityListener.class)
public class StockMovement {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "shop_id", nullable = false, updatable = false)
    private Long shopId;

    @Column(name = "part_id", nullable = false, updatable = false)
    private Long partId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "type", nullable = false, updatable = false, length = 30)
    private MovementType type;

    @Column(name = "delta", nullable = false, updatable = false, precision = 10, scale = 2)
    private BigDecimal delta;

    @Column(name = "before_quantity", nullable = false, updatable = false, precision = 10, scale = 2)
    private BigDecimal beforeQuantity;

    @Column(name = "after_quantity", nullable = false, updatable = false, precision = 10, scale = 2)
    private BigDecimal afterQuantity;

    @Column(name = "staff_id", nullable = false, updatable = false)
    private Long staffId;

    @Column(name = "vehicle_id", updatable = false)
    private Long vehicleId;

    /** CHAR(36) UUID (maintenance_record.visit_key와 같은 매핑) */
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "visit_key", updatable = false, length = 36)
    private String visitKey;

    @Column(name = "memo", updatable = false, length = 200)
    private String memo;

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    protected StockMovement() {
    }

    /** 사람이 남긴 이동(77 최초 재고·81 입출고). 차량·방문 없음. 메모는 서비스가 앞뒤 공백을 지우고 빈 값을 null로 바꿔 넘긴다. */
    public static StockMovement manual(long shopId, long partId, MovementType type, BigDecimal before, BigDecimal after,
                                       long staffId, String memo) {
        StockMovement m = new StockMovement();
        m.shopId = shopId;
        m.partId = partId;
        m.type = type;
        m.beforeQuantity = before;
        m.afterQuantity = after;
        m.delta = after.subtract(before);
        m.staffId = staffId;
        m.memo = memo;
        return m;
    }

    /**
     * 정비 사용(12 {@code parts}·84)이 남기는 이동. 12는 {@code MAINTENANCE_OUT}, 84는 {@code MAINTENANCE_CORRECTION}이고
     * 차량·방문을 함께 남긴다(표의 vehicle_id·visit_key는 정비 사용일 때만 채운다). 증감은 후 − 전이다.
     */
    public static StockMovement maintenance(long shopId, long partId, MovementType type, BigDecimal before, BigDecimal after,
                                            long staffId, long vehicleId, String visitKey) {
        if (type != MovementType.MAINTENANCE_OUT && type != MovementType.MAINTENANCE_CORRECTION) {
            throw new IllegalArgumentException("정비 사용 이동 유형만 쓴다: " + type);
        }
        StockMovement m = manual(shopId, partId, type, before, after, staffId, null);
        m.vehicleId = vehicleId;
        m.visitKey = visitKey;
        return m;
    }

    public Long getId() {
        return id;
    }

    public Long getPartId() {
        return partId;
    }

    public MovementType getType() {
        return type;
    }

    public BigDecimal getDelta() {
        return delta;
    }

    public BigDecimal getBeforeQuantity() {
        return beforeQuantity;
    }

    public BigDecimal getAfterQuantity() {
        return afterQuantity;
    }

    public Long getStaffId() {
        return staffId;
    }

    public Long getVehicleId() {
        return vehicleId;
    }

    public String getVisitKey() {
        return visitKey;
    }

    public String getMemo() {
        return memo;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
