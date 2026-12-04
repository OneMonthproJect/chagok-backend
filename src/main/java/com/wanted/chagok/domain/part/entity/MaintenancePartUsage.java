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
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

/**
 * {@code maintenance_part_usage} 표 (V8, chagok-docs#335 계약 1·2장): 방문({@code visit_key})에 쓴 부품 한 줄. 같은 방문·같은 부품은
 * 한 줄({@code uk_maintenance_part_usage_shop_id_visit_key_part_id}). 1차(75~82)는 이 표를 쓰지 않는다 — 정비 저장(12 {@code parts})·
 * 83·84(2차, dyk816)가 {@code part.api}를 거쳐 쓴다. 출처가 {@code STOCK}인 줄의 수량 차이만 {@link StockMovement}
 * ({@code MAINTENANCE_OUT}·{@code MAINTENANCE_CORRECTION})로 남긴다.
 */
// LIMIT: 1차에서는 부르는 곳이 없다 — 2차(chagok-backend#235 dyk816, 12 parts·83·84)가 쓴다. 매핑은 ddl-auto validate로 지금 검증된다
@Entity
@Table(name = "maintenance_part_usage")
@EntityListeners(AuditingEntityListener.class)
public class MaintenancePartUsage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "shop_id", nullable = false, updatable = false)
    private Long shopId;

    @Column(name = "vehicle_id", nullable = false, updatable = false)
    private Long vehicleId;

    /** CHAR(36) UUID (maintenance_record.visit_key와 같은 매핑) */
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "visit_key", nullable = false, updatable = false, length = 36)
    private String visitKey;

    @Column(name = "part_id", nullable = false, updatable = false)
    private Long partId;

    @Column(name = "quantity", nullable = false, precision = 10, scale = 2)
    private BigDecimal quantity;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "source", nullable = false, length = 20)
    private UsageSource source;

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @LastModifiedDate
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    protected MaintenancePartUsage() {
    }

    /** 사용 한 줄을 만든다. 수량 형식(단위·양수)·소유 확인은 호출한 쪽(2차 서비스)이 먼저 했다는 전제다. */
    public static MaintenancePartUsage of(long shopId, long vehicleId, String visitKey, long partId, BigDecimal quantity,
                                          UsageSource source) {
        MaintenancePartUsage u = new MaintenancePartUsage();
        u.shopId = shopId;
        u.vehicleId = vehicleId;
        u.visitKey = visitKey;
        u.partId = partId;
        u.quantity = quantity;
        u.source = source;
        return u;
    }

    /** 같은 방문·같은 부품 줄의 수량·출처를 바꾼다(84 전체 교체). */
    public void change(BigDecimal nextQuantity, UsageSource nextSource) {
        this.quantity = nextQuantity;
        this.source = nextSource;
    }

    public Long getId() {
        return id;
    }

    public Long getShopId() {
        return shopId;
    }

    public Long getVehicleId() {
        return vehicleId;
    }

    public String getVisitKey() {
        return visitKey;
    }

    public Long getPartId() {
        return partId;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }

    public UsageSource getSource() {
        return source;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }
}
