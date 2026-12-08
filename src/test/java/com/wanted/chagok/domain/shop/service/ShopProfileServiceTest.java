package com.wanted.chagok.domain.shop.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.wanted.chagok.domain.shop.dto.BrnCheck;
import com.wanted.chagok.domain.shop.dto.BusinessStatusResponse;
import com.wanted.chagok.domain.shop.dto.ShopProfileRequest;
import com.wanted.chagok.domain.shop.dto.ShopProfileResponse;
import com.wanted.chagok.domain.shop.dto.ShopProfileSaveResponse;
import com.wanted.chagok.domain.shop.entity.Shop;
import com.wanted.chagok.domain.shop.repository.ShopRepository;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.auth.StaffRole;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.global.response.ApiResponse.FieldErrorDetail;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * API 67·68 서비스 (P2-E1 계약 1·2장, chagok-docs#349 사용자 결정). 확인 순서 409 version → 409 BRN 중복 → BRN 상태(바꿀 때만) → 저장.
 * DB 없음 — 잠금·HTTP·시험 DB는 {@code ShopProfileDbTest}.
 */
class ShopProfileServiceTest {

    private static final long SHOP = 1L;
    private static final LoginStaff OWNER = new LoginStaff(10, SHOP, StaffRole.OWNER);
    private static final LoginStaff MECHANIC = new LoginStaff(11, SHOP, StaffRole.MECHANIC);
    private static final LocalDateTime CHECKED = LocalDateTime.of(2026, 12, 4, 10, 0);

    private final ShopRepository shopRepository = mock(ShopRepository.class);
    private final ShopHoursService hoursService = mock(ShopHoursService.class);
    private final ShopLookupService lookupService = mock(ShopLookupService.class);
    private final ShopChangeRecorder recorder = mock(ShopChangeRecorder.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-04T01:00:00Z"), ZoneId.of("Asia/Seoul"));
    private final ShopProfileService service = new ShopProfileService(shopRepository, hoursService, lookupService, recorder,
        new BrnDuplicateCheck(shopRepository), mock(EntityManager.class), clock, new NoTx());
    private Shop shop;

    /** DB 없는 단위 시험용: 트랜잭션 템플릿이 콜백만 부르게 한다. */
    private static final class NoTx extends org.springframework.transaction.support.AbstractPlatformTransactionManager {
        @Override protected Object doGetTransaction() { return new Object(); }
        @Override protected void doBegin(Object tx, org.springframework.transaction.TransactionDefinition def) { }
        @Override protected void doCommit(org.springframework.transaction.support.DefaultTransactionStatus status) { }
        @Override protected void doRollback(org.springframework.transaction.support.DefaultTransactionStatus status) { }
    }

    @BeforeEach
    void setUp() throws ReflectiveOperationException {
        var ctor = Shop.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        shop = ctor.newInstance();
        ReflectionTestUtils.setField(shop, "id", SHOP);
        ReflectionTestUtils.setField(shop, "name", "차곡카센터");
        ReflectionTestUtils.setField(shop, "phone", "02-0000-0001");
        ReflectionTestUtils.setField(shop, "status", "ACTIVE");
        ReflectionTestUtils.setField(shop, "brn", "1234567890");
        ReflectionTestUtils.setField(shop, "shopAddress", "");
        when(shopRepository.findById(SHOP)).thenReturn(Optional.of(shop));
    }

    private static ShopProfileRequest request(String brn, int version) {
        return new ShopProfileRequest("차곡카센터", "02-0000-0001", "박사장", "010-1234-5678", brn, "서울 중구 세종대로 110", version);
    }

    private void status(String status) {
        when(lookupService.checkBusinessStatus(anyString())).thenReturn(new BusinessStatusResponse("9876543210", status, null, CHECKED));
    }

    @Test
    @DisplayName("67 사장: 빈 값(\"\")·NULL·운영시간 미설정이 누락으로 보이고 값을 지어내지 않는다. 정비사: 대표자·사업자 정보·누락 목록 null")
    void getHidesOwnerFieldsFromMechanic() {
        ShopProfileResponse owner = service.get(OWNER);
        assertThat(owner.missingFields()).containsExactly("ownerName", "ownerPhone", "shopAddress", "businessHours");
        assertThat(owner.brn()).isEqualTo("1234567890");
        assertThat(owner.shopAddress()).isEmpty();
        assertThat(owner.profileCompleted()).isFalse();

        ShopProfileResponse mechanic = service.get(MECHANIC);
        assertThat(mechanic.name()).isEqualTo("차곡카센터");
        assertThat(mechanic.ownerName()).isNull();
        assertThat(mechanic.ownerPhone()).isNull();
        assertThat(mechanic.brn()).isNull();
        assertThat(mechanic.shopAddress()).isNull();
        assertThat(mechanic.missingFields()).isNull();
    }

    @Test
    @DisplayName("68 version이 다르면 409 CONCURRENT_MODIFICATION — BRN 중복·상태조회보다 먼저, 저장 없음")
    void versionFirst() {
        when(shopRepository.existsByBrnAndIdNot("9876543210", SHOP)).thenReturn(true);
        assertThatThrownBy(() -> service.update(OWNER, request("987-65-43210", 3)))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.CONCURRENT_MODIFICATION));
        verify(lookupService, never()).checkBusinessStatus(anyString());
        assertThat(shop.getProfileVersion()).isZero();
    }

    @Test
    @DisplayName("68 다른 정비소에 등록된 BRN(하이픈 빼고 비교)이면 409 CONFLICT + fieldErrors brn(32·54와 같은 검사, D-104) — 상태조회 전, 저장 없음")
    void duplicateBrnIsConflict() {
        when(shopRepository.existsByBrnAndIdNot("9876543210", SHOP)).thenReturn(true);
        assertThatThrownBy(() -> service.update(OWNER, request("987-65-43210", 0)))
            .isInstanceOfSatisfying(BusinessException.class, e -> {
                assertThat(e.code()).isEqualTo(ErrorCode.CONFLICT);
                assertThat(e.fieldErrors()).extracting(f -> f.field() + ":" + f.reason())
                    .containsExactly("brn:다른 정비소에 등록된 사업자등록번호입니다.");
            });
        verify(lookupService, never()).checkBusinessStatus(anyString());
        assertThat(shop.getOwnerName()).isNull();
    }

    @Test
    @DisplayName("68 자기 정비소의 기존 BRN 유지는 중복 확인·상태조회 없이 저장, brnCheck null, version +1")
    void sameBrnSkipsChecks() {
        ShopProfileSaveResponse saved = service.update(OWNER, request("123-45-67890", 0));
        verify(shopRepository, never()).existsByBrnAndIdNot(anyString(), any());
        verify(lookupService, never()).checkBusinessStatus(anyString());
        assertThat(saved.brnCheck()).isNull();
        assertThat(saved.version()).isEqualTo(1);
        assertThat(saved.ownerName()).isEqualTo("박사장");
        assertThat(saved.missingFields()).containsExactly("businessHours");
    }

    @Test
    @DisplayName("68 휴업·폐업·미등록이면 400 brn 「휴업·폐업했거나 등록되지 않은 사업자입니다.」, 저장 없음")
    void inactiveBusinessIsRejected() {
        for (String status : new String[] {"SUSPENDED", "CLOSED", "NOT_REGISTERED"}) {
            status(status);
            assertThatThrownBy(() -> service.update(OWNER, request("9876543210", 0)))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.code()).isEqualTo(ErrorCode.INVALID_INPUT);
                    assertThat(e.fieldErrors()).containsExactly(new FieldErrorDetail("brn", "휴업·폐업했거나 등록되지 않은 사업자입니다."));
                });
        }
        assertThat(shop.getBrn()).isEqualTo("1234567890");
    }

    @Test
    @DisplayName("68 상태조회 실패(UNAVAILABLE)는 저장하고 brnCheck UNCHECKED·checkedAt null, 이력에 「brnCheck」 UNCHECKED")
    void unavailableSavesUnchecked() {
        status("UNAVAILABLE");
        ShopProfileSaveResponse saved = service.update(OWNER, request("9876543210", 0));
        assertThat(saved.brnCheck()).isEqualTo(new BrnCheck("UNCHECKED", null));
        assertThat(saved.brn()).isEqualTo("9876543210");
        verify(recorder).byStaff(SHOP, 10, "brnCheck", null, "UNCHECKED");
        verify(recorder).byStaffMasked(SHOP, 10, "brn", "1234567890", "9876543210");
    }

    @Test
    @DisplayName("68 ACTIVE·시연 예외는 brnCheck ACTIVE + 확인 시각")
    void activeAndDemo() {
        status("ACTIVE");
        assertThat(service.update(OWNER, request("9876543210", 0)).brnCheck()).isEqualTo(new BrnCheck("ACTIVE", CHECKED));
        status("DEMO_EXCEPTION");
        ReflectionTestUtils.setField(shop, "brn", "1234567890");
        assertThat(service.update(OWNER, request("9876543210", 1)).brnCheck()).isEqualTo(new BrnCheck("ACTIVE", CHECKED));
    }

    @Test
    @DisplayName("68 필수 6칸 + 운영시간 설정이면 완료 시각을 남긴다(profileCompleted true), 운영시간 미설정이면 남기지 않는다")
    void completion() {
        service.update(OWNER, request("123-45-67890", 0));
        assertThat(shop.isProfileCompleted()).isFalse();
        shop.markHoursSaved(LocalDate.of(2026, 12, 4));
        ShopProfileSaveResponse saved = service.update(OWNER, request("123-45-67890", 1));
        assertThat(saved.profileCompleted()).isTrue();
        assertThat(saved.missingFields()).isEmpty();
    }

    @Test
    @DisplayName("68 요청·67·68 응답의 toString에 대표자 성명·연락처·사업자등록번호가 없다 (로그·예외 메시지로 새지 않게, dyk816 리뷰)")
    void dtoToStringHidesOwnerContact() {
        ShopProfileRequest request = new ShopProfileRequest("차곡카센터", "02-000-0000", "김대표", "010-9876-5432", "123-45-67890", "서울", 0);
        ShopProfileResponse response = new ShopProfileResponse(1, "차곡카센터", "02-000-0000", "김대표", "010-9876-5432", "1234567890",
            "서울", true, List.of(), 1, null);
        ShopProfileSaveResponse saved = ShopProfileSaveResponse.of(response, new BrnCheck(BrnCheck.ACTIVE, null));
        for (String text : List.of(request.toString(), response.toString(), saved.toString())) {
            assertThat(text).doesNotContain("김대표", "010-9876-5432", "123-45-67890", "1234567890").contains("ownerPhone=***");
        }
        assertThat(request.toString()).contains("차곡카센터");
    }
}
