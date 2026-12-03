package com.wanted.chagok.domain.shop.entity;

import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import org.hibernate.annotations.DynamicUpdate;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

/**
 * shop 표 (07 3.2, V1·V2). 읽기·개설(API 32)·정지·재개·정보 수정(54)에 필요한 칼럼을 매핑한다.
 * setter는 두지 않는다 (CONVENTIONS 5장). 상태 전이는 이 Entity가 한다.
 *
 * <p>{@code @DynamicUpdate}: UPDATE에 바뀐 칼럼만 쓴다. 정보 수정(54)이 읽은 뒤 정지(33)가 먼저 커밋돼도 54가 옛 {@code status}로
 * 덮어써 정지를 풀지 않게, 반대로 33·34가 옛 이름·연락처로 되돌리지 않게 한다(chagok-docs#301 「상태는 바뀌지 않는다」).
 * 네 칸끼리는 마지막 저장이 이긴다(version 없음, DB 변경 없음).
 */
@Entity
@DynamicUpdate
@Table(name = "shop")
@EntityListeners(AuditingEntityListener.class)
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

    // 사업자등록번호: 하이픈을 뺀 숫자 10자리로 저장한다(08 8.1 32, D-73, V2). UNIQUE 없음
    @Column(name = "brn", nullable = false, length = 20)
    private String brn;

    @Column(name = "shop_address", nullable = false, length = 200)
    private String shopAddress;

    // 이 정비소를 만든 서비스 관리자(07 3.2). V2 이전의 시드 정비소는 NULL
    @Column(name = "created_by_admin_id", updatable = false)
    private Long createdByAdminId;

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    protected Shop() {
    }

    /**
     * 정비소 개설 (API 32): {@code ACTIVE}로 만든다. 형식 검증(이름·연락처·사업자등록번호·주소)은 호출하는 쪽이 먼저 했다는 전제이고,
     * 사업자등록번호는 하이픈을 뺀 숫자만 저장한다. {@code created_at}은 감사 필드(Clock)가 채운다.
     */
    public static Shop open(String name, String phone, String brn, String shopAddress, long createdByAdminId) {
        Shop shop = new Shop();
        shop.name = name;
        shop.phone = phone;
        shop.status = "ACTIVE";
        shop.brn = digitsOnly(brn);
        shop.shopAddress = shopAddress;
        shop.createdByAdminId = createdByAdminId;
        return shop;
    }

    /**
     * 정비소 정보 수정 (API 54, chagok-docs#301): 이름·연락처·사업자등록번호·주소 네 칸만 바꾼다. 상태·id·생성일·개설한 관리자는 그대로이고,
     * 정지 정비소도 바꿀 수 있다. 형식 검증은 호출하는 쪽이 먼저 했다는 전제이고, 사업자등록번호는 32와 같이 하이픈을 뺀 숫자로 저장한다.
     * 값이 모두 같으면 바뀌는 것이 없어 UPDATE도 나가지 않는다.
     */
    public void changeInfo(String name, String phone, String brn, String shopAddress) {
        this.name = name;
        this.phone = phone;
        this.brn = digitsOnly(brn);
        this.shopAddress = shopAddress;
    }

    private static String digitsOnly(String brn) {
        return brn.replace("-", "");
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

    public String getBrn() {
        return brn;
    }

    public String getShopAddress() {
        return shopAddress;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    /**
     * 정지 (API 33): 이미 정지면 409 {@code INVALID_STATUS_TRANSITION}이고 바꾸지 않는다(멱등으로 두지 않는다, 08 8.1 33·34).
     * 정지하면 새 로그인과 이미 받은 토큰의 요청을 모두 막는다({@code AccountStatusService}, 05 POL-15). 데이터·계정은 그대로이고 재개하면
     * 같은 토큰이 다시 통한다.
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
