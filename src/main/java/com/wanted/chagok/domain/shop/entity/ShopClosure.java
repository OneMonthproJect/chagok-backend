package com.wanted.chagok.domain.shop.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDate;
import java.time.LocalDateTime;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

/** shop_closure 표 (V8 #254, P2-E1 API 71·72): 임시 휴무일. 정비소 안에서 날짜 하나에 한 행(UNIQUE). */
@Entity
@Table(name = "shop_closure")
@EntityListeners(AuditingEntityListener.class)
public class ShopClosure {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "shop_id", nullable = false, updatable = false)
    private Long shopId;

    @Column(name = "closure_date", nullable = false, updatable = false)
    private LocalDate closureDate;

    // 사유 0~50자. 없으면 NULL
    @Column(name = "reason", length = 50, updatable = false)
    private String reason;

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    protected ShopClosure() {
    }

    public static ShopClosure of(long shopId, LocalDate date, String reason) {
        ShopClosure closure = new ShopClosure();
        closure.shopId = shopId;
        closure.closureDate = date;
        closure.reason = reason;
        return closure;
    }

    public LocalDate getClosureDate() {
        return closureDate;
    }

    public String getReason() {
        return reason;
    }
}
