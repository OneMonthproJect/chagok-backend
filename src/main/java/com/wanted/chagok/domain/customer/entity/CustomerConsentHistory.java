package com.wanted.chagok.domain.customer.entity;

import com.wanted.chagok.domain.customer.api.ConsentSource;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * {@code customer_consent_history} 표 (V7, P2-B5): 안내 수신 동의가 바뀐 때마다 1행. 한 번 남기면 고치거나 지우지 않아
 * setter가 없고 {@code updated_at}도 없다. 시각은 호출하는 쪽이 {@code Clock}에서 꺼내 넘긴다.
 */
@Entity
@Table(name = "customer_consent_history")
public class CustomerConsentHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "shop_id", nullable = false, updatable = false)
    private Long shopId;

    @Column(name = "customer_id", nullable = false, updatable = false)
    private Long customerId;

    /** 바뀐 뒤의 값 */
    @Column(name = "consent", nullable = false, updatable = false)
    private boolean consent;

    @Column(name = "changed_at", nullable = false, updatable = false)
    private LocalDateTime changedAt;

    @Column(name = "changed_by_staff_id", nullable = false, updatable = false)
    private Long changedByStaffId;

    // validate가 MySQL enum 타입을 기대해 실패하는 것을 막으려 VARCHAR로 고정한다 (07 6.2)
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "source", nullable = false, updatable = false, length = 20)
    private ConsentSource source;

    protected CustomerConsentHistory() {
    }

    private CustomerConsentHistory(long shopId, long customerId, boolean consent, LocalDateTime changedAt,
                                   long changedByStaffId, ConsentSource source) {
        this.shopId = shopId;
        this.customerId = customerId;
        this.consent = consent;
        this.changedAt = changedAt;
        this.changedByStaffId = changedByStaffId;
        this.source = source;
    }

    public static CustomerConsentHistory of(long shopId, long customerId, boolean consent, LocalDateTime changedAt,
                                            long changedByStaffId, ConsentSource source) {
        return new CustomerConsentHistory(shopId, customerId, consent, changedAt, changedByStaffId, source);
    }

    public Long getId() {
        return id;
    }

    public boolean isConsent() {
        return consent;
    }

    public LocalDateTime getChangedAt() {
        return changedAt;
    }

    public Long getChangedByStaffId() {
        return changedByStaffId;
    }

    public ConsentSource getSource() {
        return source;
    }
}
