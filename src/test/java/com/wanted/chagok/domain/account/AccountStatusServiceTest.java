package com.wanted.chagok.domain.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.wanted.chagok.domain.account.entity.Staff;
import com.wanted.chagok.domain.account.repository.StaffRepository;
import com.wanted.chagok.domain.account.repository.StaffTermsRow;
import com.wanted.chagok.domain.account.repository.TermsAgreementRepository;
import com.wanted.chagok.domain.account.service.AccountStatusService;
import com.wanted.chagok.domain.account.service.TermsPolicy;
import com.wanted.chagok.domain.shop.api.ShopReader;
import com.wanted.chagok.domain.shop.api.ShopRef;
import com.wanted.chagok.global.auth.AccountStatus;
import com.wanted.chagok.global.auth.StaffRole;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanUtils;
import org.springframework.test.util.ReflectionTestUtils;

/** 계정 상태 판정 (08 0.6의 1·1b·2·3·4·5번, D-60·D-61, P2-E1). 순서: 행 없음 → 정비소 정지 → 비활성 → 임시 비밀번호 → 약관 동의 전 사장 → 사업장정보 미완료 사장. */
class AccountStatusServiceTest {

    private static final String VERSION = "2026-11-23";

    private final StaffRepository staffRepository = mock(StaffRepository.class);
    private final TermsAgreementRepository terms = mock(TermsAgreementRepository.class);
    private final ShopReader shopReader = mock(ShopReader.class);
    private final AccountStatusService service =
        new AccountStatusService(staffRepository, terms, new TermsPolicy(VERSION), shopReader);

    private boolean agreed;

    {
        shopSuspended(1L, false); // 기본은 정지 아님. 정지를 보는 시험만 바꾼다
    }

    private void shopSuspended(long shopId, boolean suspended) {
        when(shopReader.findById(shopId)).thenReturn(Optional.of(new ShopRef(shopId, "정비소", "02-000-0000", suspended, true)));
    }

    private Staff staff(StaffRole role, boolean passwordChangeRequired) {
        Staff staff = BeanUtils.instantiateClass(Staff.class);
        ReflectionTestUtils.setField(staff, "id", 7L);
        ReflectionTestUtils.setField(staff, "shopId", 1L);
        ReflectionTestUtils.setField(staff, "role", role);
        ReflectionTestUtils.setField(staff, "passwordChangeRequired", passwordChangeRequired);
        // 동의 유무는 한 쿼리의 두 번째 값(#269) — 시험마다 agreed를 바꾸면 그 값이 나온다
        when(staffRepository.findWithTermsAgreed(7L, VERSION)).thenAnswer(inv -> Optional.of(new StaffTermsRow(staff, agreed)));
        return staff;
    }

    @Test
    void 계정_행이_없으면_NOT_FOUND() {
        when(staffRepository.findWithTermsAgreed(7L, VERSION)).thenReturn(Optional.empty());
        assertThat(service.read(7)).isEqualTo(AccountStatus.NOT_FOUND);
    }

    @Test
    void 비활성은_임시_비밀번호와_약관보다_먼저다() {
        Staff staff = staff(StaffRole.MECHANIC, true);
        ReflectionTestUtils.setField(staff, "active", false);
        assertThat(service.read(7)).isEqualTo(AccountStatus.INACTIVE);

        Staff owner = staff(StaffRole.OWNER, true);
        ReflectionTestUtils.setField(owner, "active", false);
        agreed = false;
        assertThat(service.read(7)).isEqualTo(AccountStatus.INACTIVE);
    }

    @Test
    void 임시_비밀번호가_약관보다_먼저다() {
        staff(StaffRole.OWNER, true);
        agreed = false;
        assertThat(service.read(7)).isEqualTo(AccountStatus.PASSWORD_CHANGE_REQUIRED);
    }

    @Test
    void 약관_동의_기록이_없는_사장은_TERMS_AGREEMENT_REQUIRED() {
        staff(StaffRole.OWNER, false);
        agreed = false;
        assertThat(service.read(7)).isEqualTo(AccountStatus.TERMS_AGREEMENT_REQUIRED);
    }

    @Test
    void 현재_버전에_동의한_정비소의_사장은_OK() {
        staff(StaffRole.OWNER, false);
        agreed = true;
        assertThat(service.read(7)).isEqualTo(AccountStatus.OK);
    }

    @Test
    void 정비사는_동의_기록이_없어도_OK() {
        staff(StaffRole.MECHANIC, false);
        assertThat(service.read(7)).isEqualTo(AccountStatus.OK);
    }

    @Test
    void 정비소가_정지면_사장도_정비사도_SHOP_SUSPENDED() {
        shopSuspended(1L, true);
        staff(StaffRole.OWNER, false);
        assertThat(service.read(7)).isEqualTo(AccountStatus.SHOP_SUSPENDED);
        staff(StaffRole.MECHANIC, false);
        assertThat(service.read(7)).isEqualTo(AccountStatus.SHOP_SUSPENDED);
    }

    @Test
    void 정지는_비활성_임시_비밀번호_약관보다_먼저다() {
        shopSuspended(1L, true);
        Staff inactive = staff(StaffRole.MECHANIC, true);
        ReflectionTestUtils.setField(inactive, "active", false);
        assertThat(service.read(7)).isEqualTo(AccountStatus.SHOP_SUSPENDED); // 01 로그인과 같은 순서 (계약 ⓐ)

        staff(StaffRole.OWNER, true);
        agreed = false;
        assertThat(service.read(7)).isEqualTo(AccountStatus.SHOP_SUSPENDED);
    }

    @Test
    void 재개하면_같은_계정이_다시_OK() {
        staff(StaffRole.MECHANIC, false);
        shopSuspended(1L, true);
        assertThat(service.read(7)).isEqualTo(AccountStatus.SHOP_SUSPENDED);
        shopSuspended(1L, false);
        assertThat(service.read(7)).isEqualTo(AccountStatus.OK);
    }

    @Test
    void 정비소_행이_없으면_NOT_FOUND() {
        staff(StaffRole.OWNER, false);
        when(shopReader.findById(1L)).thenReturn(Optional.empty());
        assertThat(service.read(7)).isEqualTo(AccountStatus.NOT_FOUND); // 계약 ⓕ: 401
    }

    @Test
    void 정비소는_staff_행의_shop_id로_읽는다() {
        Staff staff = staff(StaffRole.OWNER, false);
        ReflectionTestUtils.setField(staff, "shopId", 5L);
        shopSuspended(5L, true);
        agreed = true;
        assertThat(service.read(7)).isEqualTo(AccountStatus.SHOP_SUSPENDED);
        verify(shopReader).findById(5L);
        verify(shopReader, never()).findById(1L);
    }

    @Test
    void 정비소_정지는_계정_행이_없으면_조회하지_않는다() {
        when(staffRepository.findWithTermsAgreed(7L, VERSION)).thenReturn(Optional.empty());
        assertThat(service.read(7)).isEqualTo(AccountStatus.NOT_FOUND);
        verifyNoInteractions(shopReader);
    }

    // ---- P2-E1 08 0.6 새 5번: 사업장 필수정보 미완료 사장 ----

    private void shopIncomplete() {
        when(shopReader.findById(1L)).thenReturn(Optional.of(new ShopRef(1L, "정비소", "02-000-0000", false, false)));
    }

    @Test
    void 사업장정보가_미완료인_사장은_SHOP_PROFILE_REQUIRED() {
        shopIncomplete();
        staff(StaffRole.OWNER, false);
        agreed = true;
        assertThat(service.read(7)).isEqualTo(AccountStatus.SHOP_PROFILE_REQUIRED);
    }

    @Test
    void 사업장정보_미완료여도_정비사는_OK() {
        shopIncomplete();
        staff(StaffRole.MECHANIC, false);
        assertThat(service.read(7)).isEqualTo(AccountStatus.OK);
    }

    @Test
    void 임시_비밀번호와_약관이_사업장정보보다_먼저다() {
        shopIncomplete();
        staff(StaffRole.OWNER, true);
        agreed = false;
        assertThat(service.read(7)).isEqualTo(AccountStatus.PASSWORD_CHANGE_REQUIRED);
        staff(StaffRole.OWNER, false);
        assertThat(service.read(7)).isEqualTo(AccountStatus.TERMS_AGREEMENT_REQUIRED);
    }

    @Test
    void 정지와_비활성도_사업장정보보다_먼저다() {
        when(shopReader.findById(1L)).thenReturn(Optional.of(new ShopRef(1L, "정비소", "02-000-0000", true, false)));
        staff(StaffRole.OWNER, false);
        assertThat(service.read(7)).isEqualTo(AccountStatus.SHOP_SUSPENDED);
        shopIncomplete();
        Staff inactive = staff(StaffRole.OWNER, false);
        ReflectionTestUtils.setField(inactive, "active", false);
        assertThat(service.read(7)).isEqualTo(AccountStatus.INACTIVE);
    }

    @Test
    void 요청마다의_확인은_약관을_따로_조회하지_않는다() {
        staff(StaffRole.OWNER, false);
        agreed = true;
        assertThat(service.read(7)).isEqualTo(AccountStatus.OK);
        verify(staffRepository).findWithTermsAgreed(7L, VERSION); // 현재 버전으로 한 쿼리
        verifyNoInteractions(terms);
        verify(staffRepository, never()).findById(7L);
    }
}
