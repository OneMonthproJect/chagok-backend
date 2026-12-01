package com.wanted.chagok.domain.shop.entity;

import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

/**
 * shop 표 (07 3.2, V1). 읽기·정지·재개에 필요한 칼럼만 매핑한다. 개설(API 32)에서 나머지 칼럼을 더한다.
 * setter는 두지 않는다 (CONVENTIONS 5장). 상태 전이는 이 Entity가 한다.
 */
@Entity
@Table(name = "shop")
public class Shop {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "name", nullable = false, length = 50)
    private String name;

    @Column(name = "phone", nullable = false, length = 20)
    private String phone;

    // ACTIVE | SUSPENDED (V1 ck_shop_status)
    @Column(name = "status", nullable = false, length = 20)
    private String status;

    // 읽기만 한다(API 31). 값은 개설(API 32)이 넣는다
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    protected Shop() {
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getPhone() {
        return phone;
    }

    public String getStatus() {
        return status;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    /**
     * 정지 (API 33): 이미 정지면 409 {@code INVALID_STATUS_TRANSITION}이고 바꾸지 않는다(멱등으로 두지 않는다, 08 8.1 33·34).
     * 정지는 새 로그인만 막는다. 데이터·계정은 그대로이고 이미 받은 토큰은 막지 않는다(P2, 05 POL-15).
     */
    public void suspend() {
        if (isSuspended()) {
            throw new BusinessException(ErrorCode.INVALID_STATUS_TRANSITION);
        }
        this.status = "SUSPENDED";
    }

    /** 재개 (API 34): 이미 이용 중이면 409 {@code INVALID_STATUS_TRANSITION}이다. */
    public void resume() {
        if (!isSuspended()) {
            throw new BusinessException(ErrorCode.INVALID_STATUS_TRANSITION);
        }
        this.status = "ACTIVE";
    }

    /** 정지된 정비소인가 (08 01 {@code SHOP_SUSPENDED}, 07 3.2). */
    public boolean isSuspended() {
        return "SUSPENDED".equals(status);
    }
}
