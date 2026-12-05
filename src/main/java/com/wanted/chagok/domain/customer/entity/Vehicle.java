package com.wanted.chagok.domain.customer.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import java.time.LocalDateTime;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.SqlTypes;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

/**
 * vehicle 테이블 (07 3.5, V1). 같은 정비소의 고객에만 붙는다(DB 복합 FK). 차량번호 중복은 막지 않는다.
 * 고객은 {@code customerId}로만 가리킨다(복합 FK (shop_id, customer_id)를 JPA 연관으로 풀지 않는다).
 */
@Entity
@Table(name = "vehicle")
@EntityListeners(AuditingEntityListener.class)
public class Vehicle {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "shop_id", nullable = false, updatable = false)
    private long shopId;

    @Column(name = "customer_id", nullable = false, updatable = false)
    private long customerId;

    @Column(name = "plate_number", nullable = false, length = 20)
    private String plateNumber;

    @Column(length = 50)
    private String model;

    @JdbcTypeCode(SqlTypes.SMALLINT)
    @Column(name = "model_year")
    private Integer modelYear;

    /** 07 3.5 {@code latest_mileage}. 06 요청에서는 {@code mileage}라고 부른다(08). */
    @Column(name = "latest_mileage")
    private Integer latestMileage;

    /** 차량 비활성 여부의 반대 (07 3.5, V4). 고객이 비활성이어도 이 값은 바뀌지 않는다 (04 F-CUS-10). */
    @Column(nullable = false)
    private boolean active = true;

    /** 동시 수정 확인용 번호 (07 4장, POL-124). 0에서 시작하고, 값이 바뀌어 저장될 때마다 JPA가 1 올린다. */
    @Version
    @Column(name = "version", nullable = false)
    private Integer version;

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @LastModifiedDate
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    protected Vehicle() {
    }

    private Vehicle(long shopId, long customerId, String plateNumber, String model, Integer modelYear,
        Integer latestMileage) {
        this.shopId = shopId;
        this.customerId = customerId;
        this.plateNumber = plateNumber;
        this.model = model;
        this.modelYear = modelYear;
        this.latestMileage = latestMileage;
    }

    public static Vehicle register(long shopId, long customerId, String plateNumber, String model, Integer modelYear,
        Integer latestMileage) {
        return new Vehicle(shopId, customerId, plateNumber, model, modelYear, latestMileage);
    }

    /**
     * 방문·정비 기록 저장 때 차량 값을 채운다 (04 F-MNT-01, 05 POL-60).
     * 연식은 비어 있을 때만 채우고(이미 있으면 그대로), 최근 주행거리는 비어 있거나 더 클 때만 갱신한다(작으면 그대로).
     * 값의 범위 검증은 호출하는 서비스가 한다.
     */
    public void applyVisit(Integer modelYear, Integer mileage) {
        if (this.modelYear == null && modelYear != null) {
            this.modelYear = modelYear;
        }
        if (mileage != null && (this.latestMileage == null || mileage > this.latestMileage)) {
            this.latestMileage = mileage;
        }
    }

    /** 요청 {@code version}이 DB 값과 같은지 서버가 직접 비교한다 (08 23번). 다르면 409 {@code CONCURRENT_MODIFICATION}. */
    public void requireVersion(int expectedVersion) {
        if (version == null || version != expectedVersion) {
            throw new BusinessException(ErrorCode.CONCURRENT_MODIFICATION);
        }
    }

    /**
     * 보낸 필드만 바꾼다 (04 F-CUS-06). {@code null}은 "보내지 않음"이라 비우는 수정은 없다(차종은 필수, 연식·주행거리는
     * 값이 있으면 비울 수 없다). 고객은 바꾸지 않는다. 값이 지금과 같으면 {@code version}도 오르지 않는다.
     * 방문 기록의 {@link #applyVisit}와 달리 최근 주행거리를 지금보다 작게도 고칠 수 있다.
     */
    public void update(String plateNumber, String model, Integer modelYear, Integer latestMileage) {
        if (plateNumber != null) {
            this.plateNumber = plateNumber;
        }
        if (model != null) {
            this.model = model;
        }
        if (modelYear != null) {
            this.modelYear = modelYear;
        }
        if (latestMileage != null) {
            this.latestMileage = latestMileage;
        }
    }

    /**
     * 고객 익명화(API 49) 때 차량 번호를 {@code 익명-{vehicleId}}로 바꾼다 (D-82, 05 POL-43). 번호가 남으면 고객을 다시 알아볼 수 있다.
     * 차종·연식·주행거리와 {@code active}는 바꾸지 않는다.
     */
    public void anonymizePlate() {
        this.plateNumber = "익명-" + id;
    }

    /** 비활성화 (F-CUS-10, API 46). 이미 비활성이면 409 {@code INVALID_STATUS_TRANSITION}(멱등 아님). */
    public void deactivate() {
        if (!active) {
            throw new BusinessException(ErrorCode.INVALID_STATUS_TRANSITION);
        }
        this.active = false;
    }

    /** 활성화 (API 47). 이미 활성이면 409 {@code INVALID_STATUS_TRANSITION}. */
    public void activate() {
        if (active) {
            throw new BusinessException(ErrorCode.INVALID_STATUS_TRANSITION);
        }
        this.active = true;
    }

    /** 새 예약·방문 접수·정비 기록은 활성 차량에만 한다 (04 F-CUS-10). 비활성이면 409 {@code INVALID_STATUS_TRANSITION}. */
    public void requireActive() {
        if (!active) {
            throw new BusinessException(ErrorCode.INVALID_STATUS_TRANSITION);
        }
    }

    public Long getId() {
        return id;
    }

    public long getShopId() {
        return shopId;
    }

    public long getCustomerId() {
        return customerId;
    }

    public String getPlateNumber() {
        return plateNumber;
    }

    public String getModel() {
        return model;
    }

    public Integer getModelYear() {
        return modelYear;
    }

    public Integer getLatestMileage() {
        return latestMileage;
    }

    public boolean isActive() {
        return active;
    }

    public Integer getVersion() {
        return version;
    }
}
