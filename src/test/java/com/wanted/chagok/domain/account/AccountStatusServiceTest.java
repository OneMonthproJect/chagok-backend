package com.wanted.chagok.domain.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.wanted.chagok.domain.account.entity.Staff;
import com.wanted.chagok.domain.account.repository.StaffRepository;
import com.wanted.chagok.domain.account.repository.TermsAgreementRepository;
import com.wanted.chagok.domain.account.service.AccountStatusService;
import com.wanted.chagok.domain.account.service.TermsPolicy;
import com.wanted.chagok.global.auth.AccountStatus;
import com.wanted.chagok.global.auth.StaffRole;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanUtils;
import org.springframework.test.util.ReflectionTestUtils;

/** 계정 상태 판정 (08 0.6의 1·3·4번, D-60·D-61). 순서: 행 없음 → 임시 비밀번호 → 약관 동의 전 사장. */
class AccountStatusServiceTest {

    private static final String VERSION = "2026-11-23";

    private final StaffRepository staffRepository = mock(StaffRepository.class);
    private final TermsAgreementRepository terms = mock(TermsAgreementRepository.class);
    private final AccountStatusService service = new AccountStatusService(staffRepository, terms, new TermsPolicy(VERSION));

    private Staff staff(StaffRole role, boolean passwordChangeRequired) {
        Staff staff = BeanUtils.instantiateClass(Staff.class);
        ReflectionTestUtils.setField(staff, "id", 7L);
        ReflectionTestUtils.setField(staff, "shopId", 1L);
        ReflectionTestUtils.setField(staff, "role", role);
        ReflectionTestUtils.setField(staff, "passwordChangeRequired", passwordChangeRequired);
        when(staffRepository.findById(7L)).thenReturn(Optional.of(staff));
        return staff;
    }

    @Test
    void 계정_행이_없으면_NOT_FOUND() {
        when(staffRepository.findById(7L)).thenReturn(Optional.empty());
        assertThat(service.read(7)).isEqualTo(AccountStatus.NOT_FOUND);
    }

    @Test
    void 비활성은_임시_비밀번호와_약관보다_먼저다() {
        Staff staff = staff(StaffRole.MECHANIC, true);
        ReflectionTestUtils.setField(staff, "active", false);
        assertThat(service.read(7)).isEqualTo(AccountStatus.INACTIVE);

        Staff owner = staff(StaffRole.OWNER, true);
        ReflectionTestUtils.setField(owner, "active", false);
        when(terms.existsByShopIdAndTermsVersion(1L, VERSION)).thenReturn(false);
        assertThat(service.read(7)).isEqualTo(AccountStatus.INACTIVE);
    }

    @Test
    void 임시_비밀번호가_약관보다_먼저다() {
        staff(StaffRole.OWNER, true);
        when(terms.existsByShopIdAndTermsVersion(1L, VERSION)).thenReturn(false);
        assertThat(service.read(7)).isEqualTo(AccountStatus.PASSWORD_CHANGE_REQUIRED);
    }

    @Test
    void 약관_동의_기록이_없는_사장은_TERMS_AGREEMENT_REQUIRED() {
        staff(StaffRole.OWNER, false);
        when(terms.existsByShopIdAndTermsVersion(1L, VERSION)).thenReturn(false);
        assertThat(service.read(7)).isEqualTo(AccountStatus.TERMS_AGREEMENT_REQUIRED);
    }

    @Test
    void 현재_버전에_동의한_정비소의_사장은_OK() {
        staff(StaffRole.OWNER, false);
        when(terms.existsByShopIdAndTermsVersion(1L, VERSION)).thenReturn(true);
        assertThat(service.read(7)).isEqualTo(AccountStatus.OK);
    }

    @Test
    void 정비사는_동의_기록이_없어도_OK() {
        staff(StaffRole.MECHANIC, false);
        assertThat(service.read(7)).isEqualTo(AccountStatus.OK);
    }
}
