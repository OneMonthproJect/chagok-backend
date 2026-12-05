package com.wanted.chagok.domain.account.entity;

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
 * {@code terms_agreement} 표 (07 4.4, V3, D-61): 사장이 정비소를 대표해 서비스 이용약관에 동의한 기록. 최소 기록만 둔다(정비소·동의한 사장·
 * 약관 버전·시각). 한 번 남기면 고치거나 지우지 않아 setter가 없고, 같은 정비소가 같은 버전에 두 번 기록되지 않는다
 * ({@code uk_terms_agreement_shop_id_terms_version}). 정비소·계정은 ID로만 가진다(CONVENTIONS 5장).
 */
@Entity
@Table(name = "terms_agreement")
@EntityListeners(AuditingEntityListener.class)
public class TermsAgreement {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "shop_id", nullable = false, updatable = false)
    private Long shopId;

    @Column(name = "staff_id", nullable = false, updatable = false)
    private Long staffId;

    @Column(name = "terms_version", nullable = false, updatable = false, length = 20)
    private String termsVersion;

    @Column(name = "accepted_at", nullable = false, updatable = false)
    private LocalDateTime acceptedAt;

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    protected TermsAgreement() {
    }

    private TermsAgreement(long shopId, long staffId, String termsVersion, LocalDateTime acceptedAt) {
        this.shopId = shopId;
        this.staffId = staffId;
        this.termsVersion = termsVersion;
        this.acceptedAt = acceptedAt;
    }

    /**
     * 약관 동의 기록 (API 52). 사장 여부·현재 버전과 같은지는 호출하는 쪽이 먼저 확인했다는 전제다.
     *
     * @param acceptedAt 동의한 시각 — 호출하는 쪽이 {@code Clock}에서 꺼내 넘긴다(Entity는 시각을 직접 읽지 않는다)
     */
    public static TermsAgreement agree(long shopId, long staffId, String termsVersion, LocalDateTime acceptedAt) {
        return new TermsAgreement(shopId, staffId, termsVersion, acceptedAt);
    }

    public Long getId() {
        return id;
    }

    public Long getShopId() {
        return shopId;
    }

    public Long getStaffId() {
        return staffId;
    }

    public String getTermsVersion() {
        return termsVersion;
    }

    public LocalDateTime getAcceptedAt() {
        return acceptedAt;
    }
}
