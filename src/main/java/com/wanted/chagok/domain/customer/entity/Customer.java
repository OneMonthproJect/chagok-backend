package com.wanted.chagok.domain.customer.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import com.wanted.chagok.domain.customer.api.CustomerStatus;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import java.time.LocalDateTime;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

/** customer 테이블 (07 3.4, V1). 정비소 데이터이므로 조회는 항상 {@code shopId}와 함께. */
@Entity
@Table(name = "customer")
@EntityListeners(AuditingEntityListener.class)
public class Customer {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "shop_id", nullable = false, updatable = false)
    private long shopId;

    @Column(nullable = false, length = 50)
    private String name;

    @Column(nullable = false, length = 20)
    private String phone;

    @Column(nullable = false)
    private boolean consent;

    /** 고객 상태 (07 3.4, V4). {@code ANONYMIZED}는 {@link #anonymize}로만 되고 되돌릴 수 없다. */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private CustomerStatus status = CustomerStatus.ACTIVE;

    /** 익명화 시각 (07 3.4, V4). {@code status = ANONYMIZED}일 때만 값이 있다(DB CHECK {@code ck_customer_status_anonymized_at}). */
    @Column(name = "anonymized_at")
    private LocalDateTime anonymizedAt;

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

    protected Customer() {
    }

    private Customer(long shopId, String name, String phone, boolean consent) {
        this.shopId = shopId;
        this.name = name;
        this.phone = phone;
        this.consent = consent;
    }

    /** 신규 등록. 값 검증(길이·형식)은 요청 DTO가 하고, 여기서는 저장할 값만 받는다. */
    public static Customer register(long shopId, String name, String phone, boolean consent) {
        return new Customer(shopId, name, phone, consent);
    }

    /** 요청 {@code version}이 DB 값과 같은지 서버가 직접 비교한다 (08 22번). 다르면 409 {@code CONCURRENT_MODIFICATION}. */
    public void requireVersion(int expectedVersion) {
        if (version == null || version != expectedVersion) {
            throw new BusinessException(ErrorCode.CONCURRENT_MODIFICATION);
        }
    }

    /**
     * 보낸 필드만 바꾼다 (04 F-CUS-06). {@code null}은 "보내지 않음"이다. 값이 지금과 같으면 아무것도 바뀌지 않아
     * 저장해도 UPDATE가 없고 {@code version}도 오르지 않는다. 값 검증은 요청 DTO가 한다.
     */
    public void update(String name, String phone, Boolean consent) {
        if (name != null) {
            this.name = name;
        }
        if (phone != null) {
            this.phone = phone;
        }
        if (consent != null) {
            this.consent = consent;
        }
    }

    /**
     * 비활성화 (F-CUS-10, API 43). 이미 비활성이거나 익명화된 고객이면 409 {@code INVALID_STATUS_TRANSITION}(멱등 아님).
     * 유효 예약 확인 같은 업무 조건은 호출하는 쪽이 한다.
     */
    public void deactivate() {
        requireStatus(CustomerStatus.ACTIVE);
        this.status = CustomerStatus.INACTIVE;
    }

    /** 활성화 (API 44). 이미 활성이거나 익명화된 고객이면 409 {@code INVALID_STATUS_TRANSITION}. */
    public void activate() {
        requireStatus(CustomerStatus.INACTIVE);
        this.status = CustomerStatus.ACTIVE;
    }

    /** 익명화한 고객의 이름 (04 F-CUS-11, 07 1장). */
    public static final String ANONYMIZED_NAME = "(삭제된 고객)";

    /**
     * 익명화 (F-CUS-11, API 49). 이름·연락처를 지우고 동의를 해제하며 {@code status}와 {@code anonymizedAt}을 <b>한 번에</b> 바꾼다
     * (07 3.4: 한쪽만 바뀐 행은 DB가 막는다). 되돌릴 수 없다. 이미 익명화된 고객이면 409 {@code INVALID_STATUS_TRANSITION}(멱등 아님).
     * 5년 경과·유효 예약 같은 업무 조건은 호출하는 쪽이 확인한다.
     */
    public void anonymize(LocalDateTime now) {
        if (status == CustomerStatus.ANONYMIZED) {
            throw new BusinessException(ErrorCode.INVALID_STATUS_TRANSITION);
        }
        this.name = ANONYMIZED_NAME;
        this.phone = "";
        this.consent = false;
        this.status = CustomerStatus.ANONYMIZED;
        this.anonymizedAt = now;
    }

    /** 삭제(API 45) 전 상태 확인. 익명화된 고객이면 409 {@code INVALID_STATUS_TRANSITION}. */
    public void requireDeletable() {
        if (status == CustomerStatus.ANONYMIZED) {
            throw new BusinessException(ErrorCode.INVALID_STATUS_TRANSITION);
        }
    }

    /**
     * 고객·차량 정보 수정(API 22·23, K21)과 그 고객 차량의 정비 기록 수정(37)·지난 예약 정정(40, K22) 전 상태 확인.
     * 익명화된 고객이면 409 {@code INVALID_STATUS_TRANSITION}: 지운 이름·연락처·차량 번호가 수정으로 되살아나거나 되돌릴 수 없는
     * 익명화 뒤 기록·예약이 바뀌면 안 된다(05 POL-43, chagok-docs#305). 비활성 고객은 수정·정정할 수 있다.
     */
    public void requireEditable() {
        if (status == CustomerStatus.ANONYMIZED) {
            throw new BusinessException(ErrorCode.INVALID_STATUS_TRANSITION);
        }
    }

    /** 새 예약·방문 접수·정비 기록·차량 추가는 활성 고객에만 한다 (04 F-CUS-10). 아니면 409 {@code INVALID_STATUS_TRANSITION}. */
    public void requireActive() {
        requireStatus(CustomerStatus.ACTIVE);
    }

    private void requireStatus(CustomerStatus expected) {
        if (status != expected) {
            throw new BusinessException(ErrorCode.INVALID_STATUS_TRANSITION);
        }
    }

    public Long getId() {
        return id;
    }

    public long getShopId() {
        return shopId;
    }

    public String getName() {
        return name;
    }

    public String getPhone() {
        return phone;
    }

    public boolean isConsent() {
        return consent;
    }

    public CustomerStatus getStatus() {
        return status;
    }

    public LocalDateTime getAnonymizedAt() {
        return anonymizedAt;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public Integer getVersion() {
        return version;
    }
}
