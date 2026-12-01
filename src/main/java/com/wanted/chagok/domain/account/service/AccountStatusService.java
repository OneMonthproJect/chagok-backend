package com.wanted.chagok.domain.account.service;

import com.wanted.chagok.domain.account.entity.Staff;
import com.wanted.chagok.domain.account.repository.StaffRepository;
import com.wanted.chagok.domain.account.repository.TermsAgreementRepository;
import com.wanted.chagok.global.auth.AccountStatus;
import com.wanted.chagok.global.auth.AccountStatusReader;
import com.wanted.chagok.global.auth.StaffRole;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 계정 상태 판정 (08 0.6, 11 3.3.1, D-60~D-62, D-79). {@code global/auth}의 {@link AccountStatusReader}를 구현한다 — 업무 판정(임시 비밀번호·
 * 현재 약관 버전 동의, 사장만 약관 D-61)과 08 0.6 표의 순서는 여기가 하고, 결과를 응답 코드로 바꾸는 일과 상태별 허용 API 표는
 * {@code global/auth}가 한다. 요청마다 불리므로 읽기 전용 트랜잭션이고 캐시는 없다(1~5인 정비소 규모, 느려지면 11 5장).
 *
 * <p>순서(앞이 먼저): 1 행 없음 → 2 비활성(F-STF-01) → 3 임시 비밀번호 → 4 약관 동의 전 사장.
 */
@Service
@Transactional(readOnly = true)
public class AccountStatusService implements AccountStatusReader {

    private final StaffRepository staffRepository;
    private final TermsAgreementRepository termsAgreementRepository;
    private final TermsPolicy termsPolicy;

    public AccountStatusService(StaffRepository staffRepository, TermsAgreementRepository termsAgreementRepository,
                                TermsPolicy termsPolicy) {
        this.staffRepository = staffRepository;
        this.termsAgreementRepository = termsAgreementRepository;
        this.termsPolicy = termsPolicy;
    }

    @Override
    public AccountStatus read(long staffId) {
        Staff staff = staffRepository.findById(staffId).orElse(null);
        if (staff == null) {
            return AccountStatus.NOT_FOUND;
        }
        if (!staff.isActive()) {
            return AccountStatus.INACTIVE; // 08 0.6 2번: 허용 API 없음(03 포함), 임시 비밀번호·약관 확인보다 먼저
        }
        if (staff.isPasswordChangeRequired()) {
            return AccountStatus.PASSWORD_CHANGE_REQUIRED;
        }
        if (termsAgreementRequired(staff)) {
            return AccountStatus.TERMS_AGREEMENT_REQUIRED;
        }
        return AccountStatus.OK;
    }

    /**
     * 사장이고 그 정비소에 현재 약관 버전 동의 기록이 없으면 true. 정비사는 항상 false (08 03·0.6 4번, D-61). 01·03 응답의
     * {@code termsAgreementRequired}도 이 한 곳의 판정을 쓴다.
     */
    public boolean termsAgreementRequired(Staff staff) {
        return staff.getRole() == StaffRole.OWNER
            && !termsAgreementRepository.existsByShopIdAndTermsVersion(staff.getShopId(), termsPolicy.currentVersion());
    }
}
