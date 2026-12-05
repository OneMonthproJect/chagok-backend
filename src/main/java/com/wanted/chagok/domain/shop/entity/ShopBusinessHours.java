package com.wanted.chagok.domain.shop.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.time.LocalTime;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

/**
 * shop_business_hours 표 (V8 #254, P2-E1 API 69·70). 정비소마다 요일 7행이고, 행이 없으면 운영시간 미설정이다.
 * 시각 규칙(30분 단위·시작 &lt; 종료·휴게는 영업시간 안)은 저장 전에 {@code ShopHoursService}가 검증한다. 휴무 요일은 시각이 모두 없다.
 */
@Entity
@Table(name = "shop_business_hours")
@EntityListeners(AuditingEntityListener.class)
public class ShopBusinessHours {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "shop_id", nullable = false, updatable = false)
    private Long shopId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "weekday", nullable = false, length = 10, updatable = false)
    private DayOfWeek weekday;

    @Column(name = "closed", nullable = false)
    private boolean closed;

    @Column(name = "open_time")
    private LocalTime openTime;

    @Column(name = "close_time")
    private LocalTime closeTime;

    @Column(name = "break_start")
    private LocalTime breakStart;

    @Column(name = "break_end")
    private LocalTime breakEnd;

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @LastModifiedDate
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    protected ShopBusinessHours() {
    }

    public static ShopBusinessHours of(long shopId, DayOfWeek weekday) {
        ShopBusinessHours hours = new ShopBusinessHours();
        hours.shopId = shopId;
        hours.weekday = weekday;
        return hours;
    }

    /** 휴무 요일이면 시각을 모두 비운다. 검증은 호출하는 쪽이 먼저 했다. */
    public void change(boolean closed, LocalTime openTime, LocalTime closeTime, LocalTime breakStart, LocalTime breakEnd) {
        this.closed = closed;
        this.openTime = closed ? null : openTime;
        this.closeTime = closed ? null : closeTime;
        this.breakStart = closed ? null : breakStart;
        this.breakEnd = closed ? null : breakEnd;
    }

    public DayOfWeek getWeekday() {
        return weekday;
    }

    public boolean isClosed() {
        return closed;
    }

    public LocalTime getOpenTime() {
        return openTime;
    }

    public LocalTime getCloseTime() {
        return closeTime;
    }

    public LocalTime getBreakStart() {
        return breakStart;
    }

    public LocalTime getBreakEnd() {
        return breakEnd;
    }
}
