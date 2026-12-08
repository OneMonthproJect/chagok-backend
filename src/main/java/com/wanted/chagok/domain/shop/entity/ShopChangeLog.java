package com.wanted.chagok.domain.shop.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

/**
 * shop_change_log 표 (V8 #254, P2-E1 계약 4장): 68·70·71·72와 관리자 54가 바꾼 칸마다 한 행. 추가만 하고 고치거나 지우지 않는다.
 * 대표자 연락처가 들어가므로 조회 API는 이번 범위 밖이다(열람 범위를 정할 때 따로). 로그에는 값을 남기지 않는다.
 */
@Entity
@Table(name = "shop_change_log")
@EntityListeners(AuditingEntityListener.class)
public class ShopChangeLog {

    public static final String STAFF = "STAFF";
    public static final String ADMIN = "ADMIN";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "shop_id", nullable = false, updatable = false)
    private Long shopId;

    // STAFF | ADMIN (ck_shop_change_log_actor_type)
    @Column(name = "actor_type", nullable = false, length = 10, updatable = false)
    private String actorType;

    @Column(name = "actor_id", nullable = false, updatable = false)
    private Long actorId;

    @Column(name = "field", nullable = false, length = 30, updatable = false)
    private String field;

    @Column(name = "before_value", length = 200, updatable = false)
    private String beforeValue;

    @Column(name = "after_value", length = 200, updatable = false)
    private String afterValue;

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    protected ShopChangeLog() {
    }

    public static ShopChangeLog of(long shopId, String actorType, long actorId, String field, String before, String after) {
        ShopChangeLog log = new ShopChangeLog();
        log.shopId = shopId;
        log.actorType = actorType;
        log.actorId = actorId;
        log.field = field;
        log.beforeValue = before;
        log.afterValue = after;
        return log;
    }

    public String getActorType() {
        return actorType;
    }

    public Long getActorId() {
        return actorId;
    }

    public String getField() {
        return field;
    }

    public String getBeforeValue() {
        return beforeValue;
    }

    public String getAfterValue() {
        return afterValue;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
