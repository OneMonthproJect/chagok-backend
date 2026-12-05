package com.wanted.chagok.domain.item.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

/**
 * service_item 테이블 (07 3.6, V1). 정비소 데이터이므로 조회는 항상 {@code shopId}와 함께.
 * {@code code}는 enum이 아니라 VARCHAR(30), {@code updated_at} 컬럼은 없다.
 */
@Entity
@Table(name = "service_item")
@EntityListeners(AuditingEntityListener.class)
public class ServiceItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "shop_id", nullable = false, updatable = false)
    private long shopId;

    @Column(nullable = false, length = 30)
    private String code;

    @Column(nullable = false, length = 30)
    private String name;

    /** SMALLINT */
    @Column(name = "cycle_months", nullable = false)
    private Short cycleMonths;

    @Column(name = "cycle_km", nullable = false)
    private Integer cycleKm;

    @Column(nullable = false)
    private boolean active;

    /** SMALLINT */
    @Column(name = "sort_order", nullable = false)
    private Short sortOrder;

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    protected ServiceItem() {
    }

    private ServiceItem(long shopId, String code, String name, int cycleMonths, int cycleKm, int sortOrder) {
        this.shopId = shopId;
        this.code = code;
        this.name = name;
        this.cycleMonths = (short) cycleMonths;
        this.cycleKm = cycleKm;
        this.active = true;
        this.sortOrder = (short) sortOrder;
    }

    /**
     * 새 정비소의 기본 기준표 6행 (07 3.6 「기본 기준표 (D-01)」, API 32 정비소 개설). 모두 쓰는({@code active}) 상태이고 {@code sort_order}는
     * 1~6이다. 기본값의 원본은 07이며 여기서 새로 정하지 않는다.
     */
    public static List<ServiceItem> defaultSet(long shopId) {
        return List.of(
            new ServiceItem(shopId, "ENGINE_OIL", "엔진오일", 6, 10000, 1),
            new ServiceItem(shopId, "AIR_CLEANER", "에어클리너", 12, 15000, 2),
            new ServiceItem(shopId, "AC_FILTER", "에어컨필터", 6, 10000, 3),
            new ServiceItem(shopId, "BRAKE_PAD", "브레이크패드", 12, 20000, 4),
            new ServiceItem(shopId, "TIRE", "타이어 상태 점검", 6, 10000, 5),
            new ServiceItem(shopId, "BATTERY", "배터리", 36, 60000, 6));
    }

    /**
     * API 56 정비소가 추가한 항목 (P1-보완 03-4, chagok-docs#316). {@code code}({@code CUSTOM_n})·{@code sort_order}(맨 뒤)는 서비스가 정한다.
     * 쓰는({@code active}) 상태로 만든다. 도면 위치는 없다(기본 6개 code에만 있음).
     */
    public static ServiceItem custom(long shopId, String code, String name, int cycleMonths, int cycleKm, int sortOrder) {
        return new ServiceItem(shopId, code, name, cycleMonths, cycleKm, sortOrder);
    }

    public Long getId() {
        return id;
    }

    public long getShopId() {
        return shopId;
    }

    public String getCode() {
        return code;
    }

    public String getName() {
        return name;
    }

    public Short getCycleMonths() {
        return cycleMonths;
    }

    public Integer getCycleKm() {
        return cycleKm;
    }

    public boolean isActive() {
        return active;
    }

    public Short getSortOrder() {
        return sortOrder;
    }

    /** API 27: 보낸 값만 바꾼다(null이면 그대로). 0 이하·범위 밖은 DTO가 이미 막았다. */
    public void update(Integer cycleMonths, Integer cycleKm, Boolean active) {
        if (cycleMonths != null) {
            this.cycleMonths = cycleMonths.shortValue();
        }
        if (cycleKm != null) {
            this.cycleKm = cycleKm;
        }
        if (active != null) {
            this.active = active;
        }
    }
}
