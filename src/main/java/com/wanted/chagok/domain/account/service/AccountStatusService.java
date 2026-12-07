package com.wanted.chagok.domain.account.service;

import com.wanted.chagok.domain.account.entity.Staff;
import com.wanted.chagok.domain.account.repository.StaffRepository;
import com.wanted.chagok.domain.account.repository.StaffTermsRow;
import com.wanted.chagok.domain.account.repository.TermsAgreementRepository;
import com.wanted.chagok.domain.shop.api.ShopReader;
import com.wanted.chagok.domain.shop.api.ShopRef;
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
 * <p>순서(앞이 먼저): 1 행 없음 → 1b 정비소 정지 → 2 비활성(F-STF-01) → 3 임시 비밀번호 → 4 약관 동의 전 사장 → 5 사업장 필수정보
 * 미완료 사장(P2-E1, chagok-docs#335 E1 계약 3장 — 완료 여부는 {@code shop.api ShopRef.profileCompleted}).
 * 정비소는 토큰의 {@code shopId}가 아니라 {@code staff} 행의 {@code shop_id}로 읽는다(격리, chagok-docs#323 ⓕ).
 */
@Service
@Transactional(readOnly = true)
public class AccountStatusService implements AccountStatusReader {

    private final StaffRepository staffRepository;
    private final TermsAgreementRepository termsAgreementRepository;
    private final TermsPolicy termsPolicy;
    private final ShopReader shopReader;

    public AccountStatusService(StaffRepository staffRepository, TermsAgreementRepository termsAgreementRepository,
                                TermsPolicy termsPolicy, ShopReader shopReader) {
        this.staffRepository = staffRepository;
        this.termsAgreementRepository = termsAgreementRepository;
        this.termsPolicy = termsPolicy;
        this.shopReader = shopReader;
    }

    @Override
    public AccountStatus read(long staffId) {
        // 직원 행과 약관 동의 유무를 한 쿼리로(chagok-backend#269 — 사장 요청 3 → 2쿼리). 정비소는 shop.api로 따로(도메인 경계), 캐시 없음
        StaffTermsRow row = staffRepository.findWithTermsAgreed(staffId, termsPolicy.currentVersion()).orElse(null);
        if (row == null) {
            return AccountStatus.NOT_FOUND;
        }
        Staff staff = row.staff();
        ShopRef shop = shopReader.findById(staff.getShopId()).orElse(null);
        if (shop == null) {
            return AccountStatus.NOT_FOUND; // FK상 없을 수 없지만 없으면 인증 실패로 본다(401)
        }
        if (shop.suspended()) {
            return AccountStatus.SHOP_SUSPENDED; // 08 0.6 1b: 비활성보다 먼저(01 로그인과 같은 순서), 허용 API 없음
        }
        if (!staff.isActive()) {
            return AccountStatus.INACTIVE; // 08 0.6 2번: 허용 API 없음(03 포함), 임시 비밀번호·약관 확인보다 먼저
        }
        if (staff.isPasswordChangeRequired()) {
            return AccountStatus.PASSWORD_CHANGE_REQUIRED;
        }
        if (ownerWithoutTerms(staff, row.termsAgreed())) {
            return AccountStatus.TERMS_AGREEMENT_REQUIRED;
        }
        if (staff.getRole() == StaffRole.OWNER && !shop.profileCompleted()) {
            return AccountStatus.SHOP_PROFILE_REQUIRED; // 08 0.6 새 5번(P2-E1): 사장만, 3·4번 다음. 정비사는 업무 계속
        }
        return AccountStatus.OK;
    }

    /**
     * 사장이고 그 정비소에 현재 약관 버전 동의 기록이 없으면 true. 정비사는 항상 false (08 03·0.6 4번, D-61). 01·03 응답의
     * {@code termsAgreementRequired}가 쓴다. 요청마다의 {@link #read}는 같은 조건을 {@link StaffRepository#findWithTermsAgreed} 한 쿼리로 본다.
     */
    public boolean termsAgreementRequired(Staff staff) {
        return staff.getRole() == StaffRole.OWNER
            && ownerWithoutTerms(staff, termsAgreementRepository.existsByShopIdAndTermsVersion(staff.getShopId(), termsPolicy.currentVersion()));
    }

    /** 약관 판정 한 곳(D-61): 사장이고 그 정비소에 현재 버전 동의가 없음. {@link #read}(한 쿼리)와 01·03({@link #termsAgreementRequired})이 함께 쓴다. */
    private static boolean ownerWithoutTerms(Staff staff, boolean agreed) {
        return staff.getRole() == StaffRole.OWNER && !agreed;
    }
}
