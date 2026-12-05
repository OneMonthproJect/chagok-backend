package com.wanted.chagok.domain.contact.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

/**
 * {@code contact_log} 표 (07 4.3, V3, D-59): 사람이 고객에게 연락한 결과의 기록. 한 번 남기면 고치거나 지우지 않아
 * setter가 없고 {@code updated_at}도 없다. "연락함(날짜)" 꼬리표는 저장하지 않고 {@code contacted_at}이 30일 이내인 가장 최근
 * 기록으로 계산한다(조회는 {@code ContactReader}).
 *
 * <p>고객은 ID로만 가진다(CONVENTIONS 5장). 다른 정비소 고객은 복합 FK({@code shop_id}, {@code customer_id})가 막고, 서버는
 * 저장 전에 {@code customer.api}로 소속을 먼저 확인한다. 기록한 계정({@code staff_id})은 토큰의 계정이라 단일 FK다.
 */
@Entity
@Table(name = "contact_log")
@EntityListeners(AuditingEntityListener.class)
public class ContactLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "shop_id", nullable = false, updatable = false)
    private Long shopId;

    @Column(name = "customer_id", nullable = false, updatable = false)
    private Long customerId;

    // validate가 MySQL enum 타입을 기대해 실패하는 것을 막으려 VARCHAR로 고정한다 (07 6.2)
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "result", nullable = false, updatable = false, length = 20)
    private ContactResult result;

    /** 기록은 수정하지 않는다. 예외는 고객 익명화(API 49) 때 {@code ContactLogRepository.clearMemos}의 일괄 UPDATE 한 곳뿐이다. */
    @Column(name = "memo", length = 200, updatable = false)
    private String memo;

    @Column(name = "contacted_at", nullable = false, updatable = false)
    private LocalDateTime contactedAt;

    @Column(name = "staff_id", nullable = false, updatable = false)
    private Long staffId;

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    protected ContactLog() {
    }

    private ContactLog(long shopId, long customerId, ContactResult result, String memo, LocalDateTime contactedAt,
                       long staffId) {
        this.shopId = shopId;
        this.customerId = customerId;
        this.result = result;
        this.memo = memo;
        this.contactedAt = contactedAt;
        this.staffId = staffId;
    }

    /**
     * 연락 결과 기록. 고객 소속·결과 값·메모 길이 확인은 호출하는 쪽이 먼저 했다는 전제다.
     *
     * @param memo        메모. 없거나 공백뿐이면 null, 그 밖에는 앞뒤 공백을 뺀 값을 저장한다 (08 8.3 29번)
     * @param contactedAt 기록한 시각 — 호출하는 쪽이 {@code Clock}에서 꺼내 넘긴다(Entity는 시각을 직접 읽지 않는다)
     * @param staffId     기록한 계정(토큰)
     */
    public static ContactLog record(long shopId, long customerId, ContactResult result, String memo,
                                    LocalDateTime contactedAt, long staffId) {
        String normalized = memo == null || memo.isBlank() ? null : memo.strip();
        return new ContactLog(shopId, customerId, result, normalized, contactedAt, staffId);
    }

    public Long getId() {
        return id;
    }

    public Long getShopId() {
        return shopId;
    }

    public Long getCustomerId() {
        return customerId;
    }

    public ContactResult getResult() {
        return result;
    }

    public String getMemo() {
        return memo;
    }

    public LocalDateTime getContactedAt() {
        return contactedAt;
    }

    public Long getStaffId() {
        return staffId;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
