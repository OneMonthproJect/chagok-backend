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
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.hibernate.annotations.DynamicUpdate;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

/**
 * shop 표 (07 3.2, V1·V2). 읽기·개설(API 32)·정지·재개·정보 수정(54)에 필요한 칼럼을 매핑한다.
 * setter는 두지 않는다 (CONVENTIONS 5장). 상태 전이는 이 Entity가 한다.
 *
 * <p>{@code @DynamicUpdate}: UPDATE에 바뀐 칼럼만 쓴다. 정보 수정(54)이 읽은 뒤 정지(33)가 먼저 커밋돼도 54가 옛 {@code status}로
 * 덮어써 정지를 풀지 않게, 반대로 33·34가 옛 이름·연락처로 되돌리지 않게 한다(chagok-docs#301 「상태는 바뀌지 않는다」).
 * 54·68은 정비소 행을 잠근 뒤 사업장정보 {@code profileVersion}을 비교·증가하므로(D-104) 낡은 화면의 저장은 409 {@code CONCURRENT_MODIFICATION}이다.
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

    // 사업자등록번호: 하이픈을 뺀 숫자 10자리로 저장한다(08 8.1 32, D-73, V2). 다른 정비소와 같은 번호는 앱 검사(D-104) + DB UNIQUE
    // uk_shop_brn_key(V11, 생성 칼럼 brn_key = NULLIF(brn, ''), D-107)로 막는다 — 빈 값은 여러 개 허용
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

    // ---- P2-E1 (V8 #254, chagok-docs#335 issuecomment-7382745373): 사장이 채우는 사업장정보·운영시간 상태 ----

    // 대표자 성명·전화번호. V8 이전 정비소는 NULL이고 「누락」으로 보인다(값을 지어내지 않음)
    @Column(name = "owner_name", length = 30)
    private String ownerName;

    @Column(name = "owner_phone", length = 20)
    private String ownerPhone;

    // 사업장정보(68·관리자 54) version. 행을 잠근 뒤 비교·증가한다(JPA @Version 아님 — 운영시간 version과 따로 센다)
    @Column(name = "profile_version", nullable = false)
    private int profileVersion;

    // 운영시간(70) version
    @Column(name = "hours_version", nullable = false)
    private int hoursVersion;

    // 운영시간을 처음 저장한 날(과거 소급 없음). 미설정이면 NULL
    @Column(name = "hours_effective_from")
    private LocalDate hoursEffectiveFrom;

    // 필수정보(6칸 + 7개 요일) 완료 시각. 한 번 남으면 지우지 않는다(필수 칸은 비울 수 없다)
    @Column(name = "profile_completed_at")
    private LocalDateTime profileCompletedAt;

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
     * 정지 정비소도 바꿀 수 있다. 형식·version·중복 확인은 호출하는 쪽이 행을 잠근 뒤 먼저 했다는 전제이고, 사업자등록번호는 32와 같이 하이픈을
     * 뺀 숫자로 저장한다. 한 칸이라도 바뀌면 사업장정보 version을 올리고(D-104, 68과 같은 값), 모두 같으면 아무것도 바꾸지 않는다(UPDATE 없음).
     *
     * @return 바뀐 칸이 있었는가
     */
    public boolean changeInfo(String name, String phone, String brn, String shopAddress) {
        String digits = digitsOnly(brn);
        if (Objects.equals(this.name, name) && Objects.equals(this.phone, phone) && Objects.equals(digitsOnly(this.brn), digits)
            && Objects.equals(this.shopAddress, shopAddress)) {
            return false;
        }
        this.name = name;
        this.phone = phone;
        this.brn = digits;
        this.shopAddress = shopAddress;
        this.profileVersion++;
        return true;
    }

    /**
     * 사업장정보 저장 (API 68, 사장): 여섯 칸을 바꾸고 사업장정보 version을 올린다. 형식·version·중복 확인은 호출하는 쪽이 행을 잠근 뒤 먼저 했다.
     * 사업자등록번호는 32·54와 같이 숫자만 저장한다.
     */
    public void changeProfile(String name, String phone, String ownerName, String ownerPhone, String brn, String shopAddress) {
        this.name = name;
        this.phone = phone;
        this.ownerName = ownerName;
        this.ownerPhone = ownerPhone;
        this.brn = digitsOnly(brn);
        this.shopAddress = shopAddress;
        this.profileVersion++;
    }

    /**
     * 운영시간이 설정되었는가: 70이 정비소 행을 잠근 채 7개 요일을 저장할 때만 적용 시작일을 채우고 지우지 않는다. 잠금 읽기로 다시 읽은 행만 보고
     * 판단하므로 68이 일반 조회 스냅샷(REPEATABLE READ)에 갇혀 방금 커밋된 운영시간을 놓치지 않는다.
     */
    public boolean isHoursConfigured() {
        return hoursEffectiveFrom != null;
    }

    /** 운영시간 저장 (API 70): version을 올리고, 처음 저장이면 그날을 적용 시작일로 남긴다(과거 소급 없음). */
    public void markHoursSaved(LocalDate today) {
        this.hoursVersion++;
        if (hoursEffectiveFrom == null) {
            hoursEffectiveFrom = today;
        }
    }

    /** 필수정보가 모두 찼으면 완료 시각을 한 번 남긴다. 이미 있으면 그대로다. */
    public void completeProfileIfReady(boolean hoursConfigured, LocalDateTime now) {
        if (profileCompletedAt == null && hoursConfigured && missingProfileFields().isEmpty()) {
            profileCompletedAt = now;
        }
    }

    /** 비어 있는 필수 칸 이름(계약 1장 {@code missingFields}의 앞 네 개). 정비소 이름·연락처는 32에서 늘 채워진다. */
    public List<String> missingProfileFields() {
        List<String> missing = new ArrayList<>();
        if (isBlank(ownerName)) {
            missing.add("ownerName");
        }
        if (isBlank(ownerPhone)) {
            missing.add("ownerPhone");
        }
        if (isBlank(brn)) {
            missing.add("brn");
        }
        if (isBlank(shopAddress)) {
            missing.add("shopAddress");
        }
        return missing;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    /** 사업자등록번호 정규화: 하이픈·공백을 뺀 숫자(저장·중복 비교에 같은 값을 쓴다, chagok-docs#349). */
    public static String digitsOnly(String brn) {
        return brn.replaceAll("[-\\s]", "");
    }

    public String getOwnerName() {
        return ownerName;
    }

    public String getOwnerPhone() {
        return ownerPhone;
    }

    public int getProfileVersion() {
        return profileVersion;
    }

    public int getHoursVersion() {
        return hoursVersion;
    }

    public LocalDate getHoursEffectiveFrom() {
        return hoursEffectiveFrom;
    }

    public boolean isProfileCompleted() {
        return profileCompletedAt != null;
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
