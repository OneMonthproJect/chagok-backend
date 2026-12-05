package com.wanted.chagok.domain.contact.entity;

import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.LocalDateTime;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

/**
 * {@code message_template} 표 (P2-A2, chagok-docs#323): 정비소가 유형별로 고쳐 쓰는 문자 본문. 행이 없으면 코드의 기본 본문을 쓴다
 * (기본 행을 넣지 않는다). 수신거부 안내 줄은 저장하지 않고 서버가 항상 맨 끝에 붙인다(D-81). 본문은 로그·오류에 남기지 않는다(POL-46).
 * 고친 계정({@code updated_by_staff_id})은 토큰의 계정이라 단일 FK다(07 5.1).
 */
@Entity
@Table(name = "message_template")
@EntityListeners(AuditingEntityListener.class)
public class MessageTemplate {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "shop_id", nullable = false, updatable = false)
    private Long shopId;

    // validate가 MySQL enum 타입을 기대해 실패하는 것을 막으려 VARCHAR로 고정한다 (07 6.2)
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "type", nullable = false, updatable = false, length = 30)
    private MessageTemplateType type;

    @Column(name = "body", nullable = false, length = 500)
    private String body;

    /** 동시 수정 확인용 번호. 0에서 시작하고 값이 바뀌어 저장될 때마다 JPA가 1 올린다. */
    @Version
    @Column(name = "version", nullable = false)
    private Integer version;

    @Column(name = "updated_by_staff_id", nullable = false)
    private Long updatedByStaffId;

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @LastModifiedDate
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    protected MessageTemplate() {
    }

    private MessageTemplate(long shopId, MessageTemplateType type, String body, long staffId) {
        this.shopId = shopId;
        this.type = type;
        this.body = body;
        this.updatedByStaffId = staffId;
    }

    /** 본문 규칙 확인은 호출하는 쪽(service)이 먼저 했다는 전제다. */
    public static MessageTemplate create(long shopId, MessageTemplateType type, String body, long staffId) {
        return new MessageTemplate(shopId, type, body, staffId);
    }

    /** 요청 {@code version}이 DB 값과 같은지 서버가 직접 비교한다. 다르면 409 {@code CONCURRENT_MODIFICATION}. */
    public void requireVersion(int expectedVersion) {
        if (version == null || version != expectedVersion) {
            throw new BusinessException(ErrorCode.CONCURRENT_MODIFICATION);
        }
    }

    /** 본문이 지금과 같으면 아무것도 바뀌지 않아 UPDATE도, {@code version} 증가도 없다. */
    public void change(String newBody, long staffId) {
        if (body.equals(newBody)) {
            return;
        }
        this.body = newBody;
        this.updatedByStaffId = staffId;
    }

    public Long getShopId() {
        return shopId;
    }

    public MessageTemplateType getType() {
        return type;
    }

    public String getBody() {
        return body;
    }

    public Integer getVersion() {
        return version;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }
}
