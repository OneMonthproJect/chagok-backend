package com.wanted.chagok.domain.account.entity;

import com.wanted.chagok.global.auth.StaffRole;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * staff 표 — 사장·정비사 계정 (07 3.3, V1). 로그인 확인과 계정 상태 확인에 필요한 칼럼을 매핑한다. 계정 발급·비활성화(P1)에서
 * 칼럼과 이름 있는 메서드를 더한다. setter는 두지 않는다 (CONVENTIONS 5장). {@code shop}은 다른 도메인이라 ID로만 가진다.
 */
@Entity
@Table(name = "staff")
public class Staff {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "shop_id", nullable = false)
    private Long shopId;

    @Column(name = "login_id", nullable = false, length = 50)
    private String loginId;

    @Column(name = "password_hash", nullable = false, length = 100)
    private String passwordHash;

    @Column(name = "name", nullable = false, length = 50)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, length = 20)
    private StaffRole role;

    // 임시 비밀번호 상태. true면 24로 새 비밀번호를 정할 때까지 CRM을 쓸 수 없다 (08 0.6 3번, D-60)
    @Column(name = "password_change_required", nullable = false)
    private boolean passwordChangeRequired;

    // 비활성 계정(F-STF-01): false면 로그인할 수 없고 이미 받은 토큰도 다음 요청부터 403 ACCOUNT_INACTIVE (08 0.6 2번, D-62). V3, 기본 TRUE
    @Column(name = "active", nullable = false)
    private boolean active = true;

    protected Staff() {
    }

    public Long getId() {
        return id;
    }

    public Long getShopId() {
        return shopId;
    }

    public String getLoginId() {
        return loginId;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public String getName() {
        return name;
    }

    public StaffRole getRole() {
        return role;
    }

    public boolean isPasswordChangeRequired() {
        return passwordChangeRequired;
    }

    public boolean isActive() {
        return active;
    }

    /**
     * 정비사 비활성화 (API 50): 삭제가 아니라 {@code active = false}다. 과거 예약·기록의 담당 이름은 그대로 남는다. 이미 비활성이면 아무것도 바꾸지
     * 않는다. 사장 계정 제외·담당 유효 예약 확인은 호출하는 쪽이 먼저 했다는 전제다(재활성화는 없다, F-STF-01).
     */
    public void deactivate() {
        this.active = false;
    }

    /**
     * 내 비밀번호 변경 (API 24): 해시를 바꾸고 임시 비밀번호 상태를 푼다. 현재 비밀번호 확인과 새 비밀번호 규칙은 service·검증이 먼저 했다는 전제다.
     *
     * @param newPasswordHash 이미 인코딩한 BCrypt 해시(원문은 Entity에 오지 않는다)
     */
    public void changePassword(String newPasswordHash) {
        this.passwordHash = newPasswordHash;
        this.passwordChangeRequired = false;
    }

    /**
     * 임시 비밀번호로 재발급 (API 35 사장, 이후 API 51 정비사): 해시를 바꾸고 다음 요청부터 새 비밀번호를 정하게 한다(0.6 3번).
     * 계정·정비 기록·담당 예약은 그대로다.
     */
    public void resetToTemporary(String temporaryPasswordHash) {
        this.passwordHash = temporaryPasswordHash;
        this.passwordChangeRequired = true;
    }
}
