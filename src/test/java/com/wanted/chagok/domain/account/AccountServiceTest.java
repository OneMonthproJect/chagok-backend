package com.wanted.chagok.domain.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.wanted.chagok.domain.account.dto.OwnerPasswordResetRequest;
import com.wanted.chagok.domain.account.dto.PasswordChangeRequest;
import com.wanted.chagok.domain.account.dto.TermsAgreementRequest;
import com.wanted.chagok.domain.account.dto.TermsAgreementResponse;
import com.wanted.chagok.domain.account.entity.Staff;
import com.wanted.chagok.domain.account.entity.TermsAgreement;
import com.wanted.chagok.domain.account.repository.StaffRepository;
import com.wanted.chagok.domain.account.repository.TermsAgreementRepository;
import com.wanted.chagok.domain.account.service.AccountService;
import com.wanted.chagok.domain.account.service.TermsPolicy;
import com.wanted.chagok.domain.shop.api.ShopReader;
import com.wanted.chagok.domain.shop.api.ShopRef;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.auth.StaffRole;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanUtils;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

/** API 24 비밀번호 변경, 52 약관 동의, 35 사장 임시 비밀번호 재발급의 업무 규칙 (08 8.1). DB 없음. */
class AccountServiceTest {

    private static final String VERSION = "2026-11-23";
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-30T01:00:00Z"), SEOUL);

    private final StaffRepository staffRepository = mock(StaffRepository.class);
    private final TermsAgreementRepository terms = mock(TermsAgreementRepository.class);
    private final ShopReader shopReader = mock(ShopReader.class);
    private final PasswordEncoder encoder = new BCryptPasswordEncoder(4);
    private AccountService service;

    @BeforeEach
    void setUp() {
        service = new AccountService(staffRepository, terms, shopReader, encoder, new TermsPolicy(VERSION), CLOCK);
    }

    private Staff staff(long id, long shopId, StaffRole role, String rawPassword, boolean passwordChangeRequired) {
        Staff staff = BeanUtils.instantiateClass(Staff.class);
        ReflectionTestUtils.setField(staff, "id", id);
        ReflectionTestUtils.setField(staff, "shopId", shopId);
        ReflectionTestUtils.setField(staff, "role", role);
        ReflectionTestUtils.setField(staff, "passwordHash", encoder.encode(rawPassword));
        ReflectionTestUtils.setField(staff, "passwordChangeRequired", passwordChangeRequired);
        return staff;
    }

    // ---- API 24 ----

    @Test
    void 현재_비밀번호가_맞으면_해시를_바꾸고_임시_상태를_푼다() {
        Staff staff = staff(7, 1, StaffRole.OWNER, "Temp#1234", true);
        when(staffRepository.findByIdAndShopId(7L, 1L)).thenReturn(Optional.of(staff));

        service.changeMyPassword(new LoginStaff(7, 1, StaffRole.OWNER), new PasswordChangeRequest("Temp#1234", "NewPass#99"));

        assertThat(staff.isPasswordChangeRequired()).isFalse();
        assertThat(encoder.matches("NewPass#99", staff.getPasswordHash())).isTrue();
        assertThat(staff.getPasswordHash()).doesNotContain("NewPass#99");
    }

    @Test
    void 현재_비밀번호가_틀리면_400_fieldErrors와_함께_거절하고_바꾸지_않는다() {
        Staff staff = staff(7, 1, StaffRole.OWNER, "Temp#1234", true);
        String before = staff.getPasswordHash();
        when(staffRepository.findByIdAndShopId(7L, 1L)).thenReturn(Optional.of(staff));

        assertThatThrownBy(() -> service.changeMyPassword(
            new LoginStaff(7, 1, StaffRole.OWNER), new PasswordChangeRequest("wrong", "NewPass#99")))
            .isInstanceOfSatisfying(BusinessException.class, e -> {
                assertThat(e.code()).isEqualTo(ErrorCode.INVALID_INPUT);
                assertThat(e.fieldErrors()).extracting("field").containsExactly("currentPassword");
            });
        assertThat(staff.getPasswordHash()).isEqualTo(before);
        assertThat(staff.isPasswordChangeRequired()).isTrue();
    }

    @Test
    void 계정_행이_없으면_401() {
        when(staffRepository.findByIdAndShopId(7L, 1L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.changeMyPassword(
            new LoginStaff(7, 1, StaffRole.OWNER), new PasswordChangeRequest("a", "NewPass#99")))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.AUTH_REQUIRED));
    }

    // ---- API 52 ----

    @Test
    void 현재_버전에_동의하면_정비소_사장_버전_시각을_기록한다() {
        when(terms.findByShopIdAndTermsVersion(1L, VERSION)).thenReturn(Optional.empty());
        when(terms.save(any(TermsAgreement.class))).thenAnswer(i -> i.getArgument(0));

        TermsAgreementResponse response =
            service.agreeTerms(new LoginStaff(7, 1, StaffRole.OWNER), new TermsAgreementRequest(VERSION));

        assertThat(response.shopId()).isEqualTo(1L);
        assertThat(response.termsVersion()).isEqualTo(VERSION);
        assertThat(response.acceptedAt()).isEqualTo(LocalDateTime.of(2026, 11, 30, 10, 0));
        verify(terms).save(any(TermsAgreement.class));
    }

    @Test
    void 이미_동의한_정비소는_새로_기록하지_않고_기존_기록을_돌려준다() {
        TermsAgreement existing = TermsAgreement.agree(1, 5, VERSION, LocalDateTime.of(2026, 11, 25, 9, 0));
        when(terms.findByShopIdAndTermsVersion(1L, VERSION)).thenReturn(Optional.of(existing));

        TermsAgreementResponse response =
            service.agreeTerms(new LoginStaff(7, 1, StaffRole.OWNER), new TermsAgreementRequest(VERSION));

        assertThat(response.acceptedAt()).isEqualTo(LocalDateTime.of(2026, 11, 25, 9, 0));
        verify(terms, never()).save(any());
    }

    @Test
    void 현재와_다른_약관_버전이면_400이고_기록하지_않는다() {
        assertThatThrownBy(() -> service.agreeTerms(new LoginStaff(7, 1, StaffRole.OWNER), new TermsAgreementRequest("1999-01-01")))
            .isInstanceOfSatisfying(BusinessException.class, e -> {
                assertThat(e.code()).isEqualTo(ErrorCode.INVALID_INPUT);
                assertThat(e.fieldErrors()).extracting("field").containsExactly("termsVersion");
            });
        verify(terms, never()).save(any());
    }

    // ---- API 35 ----

    @Test
    void 사장_비밀번호를_재발급하면_해시가_바뀌고_임시_상태가_된다() {
        Staff owner = staff(5, 2, StaffRole.OWNER, "OldPass#1", false);
        when(shopReader.findById(2L)).thenReturn(Optional.of(new ShopRef(2L, "B카센터", "02-000-0000", false)));
        when(staffRepository.findFirstByShopIdAndRoleOrderByIdAsc(2L, StaffRole.OWNER)).thenReturn(Optional.of(owner));

        service.resetOwnerPassword(2L, new OwnerPasswordResetRequest("Temp#5678"));

        assertThat(owner.isPasswordChangeRequired()).isTrue();
        assertThat(encoder.matches("Temp#5678", owner.getPasswordHash())).isTrue();
    }

    @Test
    void 없는_정비소는_404() {
        when(shopReader.findById(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.resetOwnerPassword(99L, new OwnerPasswordResetRequest("Temp#5678")))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.NOT_FOUND));
    }

    @Test
    void 사장_계정이_없는_정비소는_404() {
        when(shopReader.findById(2L)).thenReturn(Optional.of(new ShopRef(2L, "B카센터", "02-000-0000", false)));
        when(staffRepository.findFirstByShopIdAndRoleOrderByIdAsc(2L, StaffRole.OWNER)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.resetOwnerPassword(2L, new OwnerPasswordResetRequest("Temp#5678")))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.NOT_FOUND));
    }
}
