package com.wanted.chagok.domain.account.service;

import com.wanted.chagok.domain.account.dto.OwnerPasswordResetRequest;
import com.wanted.chagok.domain.account.dto.PasswordChangeRequest;
import com.wanted.chagok.domain.account.dto.StaffCreateRequest;
import com.wanted.chagok.domain.account.dto.StaffCreateResponse;
import com.wanted.chagok.domain.account.dto.StaffPasswordResetRequest;
import com.wanted.chagok.domain.account.dto.TermsAgreementRequest;
import com.wanted.chagok.domain.account.dto.TermsAgreementResponse;
import com.wanted.chagok.domain.account.entity.Staff;
import com.wanted.chagok.domain.account.entity.TermsAgreement;
import com.wanted.chagok.domain.account.repository.StaffRepository;
import com.wanted.chagok.domain.account.repository.TermsAgreementRepository;
import com.wanted.chagok.domain.account.api.OwnerAccountRegistrar;
import com.wanted.chagok.domain.shop.api.ShopReader;
import com.wanted.chagok.global.audit.AuditLog;
import com.wanted.chagok.global.audit.AuditLog.Event;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.auth.StaffRole;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 내 계정을 바꾸는 쓰기: 24 비밀번호 변경, 52 약관 동의, 35 사장 임시 비밀번호 재발급 (08 8.1, 04 F-AUTH-03·04, F-ADM-01, D-60·D-61).
 * 비밀번호 원문은 응답·로그·오류 메시지·{@code fieldErrors}에 넣지 않고 저장은 BCrypt 해시뿐이다.
 * 사장 전용·서비스 관리자 전용 판정은 {@code SecurityConfig}의 URL 규칙이 하므로 여기에 역할 {@code if}를 두지 않는다 (CONVENTIONS 4장).
 * 정비소 소속은 토큰의 {@code shopId}와 {@code staffId}로만 정한다(요청 값 없음, 08 0.1).
 */
@Service
@Transactional
public class AccountService implements OwnerAccountRegistrar {

    private static final String LOGIN_ID_UNIQUE = "uk_staff_login_id";

    private final StaffRepository staffRepository;
    private final TermsAgreementRepository termsAgreementRepository;
    private final ShopReader shopReader;
    private final PasswordEncoder passwordEncoder;
    private final TermsPolicy termsPolicy;
    private final Clock clock;

    public AccountService(StaffRepository staffRepository, TermsAgreementRepository termsAgreementRepository,
                          ShopReader shopReader, PasswordEncoder passwordEncoder, TermsPolicy termsPolicy, Clock clock) {
        this.staffRepository = staffRepository;
        this.termsAgreementRepository = termsAgreementRepository;
        this.shopReader = shopReader;
        this.passwordEncoder = passwordEncoder;
        this.termsPolicy = termsPolicy;
        this.clock = clock;
    }

    /**
     * API 24 내 비밀번호 변경 (08 8.1 24). 현재 비밀번호(임시 비밀번호 포함)가 맞으면 해시를 바꾸고 {@code password_change_required = false}.
     * 틀리면 401이 아니라 400 {@code INVALID_INPUT} + {@code fieldErrors[currentPassword]}다(화면이 로그아웃되지 않게). 토큰은 그대로 쓴다.
     * 새 비밀번호 규칙은 {@code @PasswordRule}이 형식 단계에서 이미 봤다.
     */
    public void changeMyPassword(LoginStaff login, PasswordChangeRequest request) {
        Staff staff = staffRepository.findByIdAndShopId(login.staffId(), login.shopId())
            .orElseThrow(() -> new BusinessException(ErrorCode.AUTH_REQUIRED));
        if (!passwordEncoder.matches(request.currentPassword(), staff.getPasswordHash())) {
            throw BusinessException.invalidField("currentPassword", "현재 비밀번호가 맞지 않습니다.");
        }
        staff.changePassword(passwordEncoder.encode(request.newPassword()));
        AuditLog.ok(Event.PASSWORD_CHANGED, AuditLog.staff(login.staffId()));
    }

    /**
     * API 52 약관 동의 (08 8.1 52, D-61). {@code termsVersion}이 서버의 현재 약관 버전과 같아야 한다(다르면 400 {@code INVALID_INPUT}, 화면은 03을
     * 다시 불러 최신 버전을 보여 준다). 정비소·동의한 사장(토큰)·버전·시각({@code Clock})을 기록한다. 같은 정비소가 같은 버전에 이미 동의했으면 새로
     * 기록하지 않고 기존 기록을 200으로 돌려준다(두 번 눌러도 기록 하나). 사장만 부를 수 있고(SecurityConfig), 비밀번호 변경 전이면 계정 상태
     * 확인이 먼저 403 {@code PASSWORD_CHANGE_REQUIRED}로 막는다.
     *
     * <p>같은 정비소의 두 요청이 거의 동시에 와도 기록은 하나다. 둘째는 {@code INSERT IGNORE}가 0행이라 잠금 읽기로 첫째의 기록을 읽어 200으로
     * 돌려준다(유니크 위반 예외를 쓰지 않는다 — 트랜잭션이 rollback-only가 되고 일반 읽기는 낡은 스냅샷을 본다, #277).
     */
    public TermsAgreementResponse agreeTerms(LoginStaff login, TermsAgreementRequest request) {
        String current = termsPolicy.currentVersion();
        if (!current.equals(request.termsVersion())) {
            throw BusinessException.invalidField("termsVersion", "현재 약관 버전과 다릅니다. 화면을 새로 불러 최신 약관을 확인해 주세요.");
        }
        Optional<TermsAgreement> existing = termsAgreementRepository.findByShopIdAndTermsVersion(login.shopId(), current);
        if (existing.isPresent()) {
            return toResponse(existing.get());
        }
        LocalDateTime now = LocalDateTime.now(clock);
        if (termsAgreementRepository.insertIfAbsent(login.shopId(), login.staffId(), current, now) == 1) {
            // 감사 로그(D-97 S2): 새로 기록했을 때만. 두 번 눌러 기존 기록을 돌려준 호출은 바뀐 것이 없어 남기지 않는다
            AuditLog.ok(Event.TERMS_AGREED, AuditLog.shop(login.shopId()));
            return new TermsAgreementResponse(login.shopId(), current, now);
        }
        // 동시에 온 다른 요청이 먼저 기록했다 — 그 기록을 돌려준다
        return toResponse(termsAgreementRepository.findLockedByShopIdAndTermsVersion(login.shopId(), current)
            .orElseThrow(() -> new IllegalStateException("terms_agreement 기록을 읽지 못했습니다")));
    }

    private static TermsAgreementResponse toResponse(TermsAgreement agreement) {
        return new TermsAgreementResponse(agreement.getShopId(), agreement.getTermsVersion(), agreement.getAcceptedAt());
    }

    /**
     * API 35 사장 임시 비밀번호 재발급 (08 8.1 35, 서비스 관리자). 대상은 경로 정비소의 사장 계정이다 — 없는 정비소는 404. 해시를 바꾸고
     * {@code password_change_required = true}라 그 사장이 이미 받은 토큰도 다음 요청부터 403 {@code PASSWORD_CHANGE_REQUIRED}다(0.6).
     * 현재 약관 버전 동의 기록이 있으면 약관은 다시 묻지 않는다(동의 기록은 정비소 단위). 정비소 데이터·사장 계정은 그대로다.
     */
    public void resetOwnerPassword(long shopId, OwnerPasswordResetRequest request) {
        shopReader.findById(shopId).orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        Staff owner = staffRepository.findFirstByShopIdAndRoleOrderByIdAsc(shopId, StaffRole.OWNER)
            .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        owner.resetToTemporary(passwordEncoder.encode(request.temporaryPassword()));
        AuditLog.ok(Event.PASSWORD_RESET, AuditLog.staff(owner.getId()));
    }

    /**
     * API 26 정비사 계정 발급 (08 8.1 26, D-60). 역할 {@code MECHANIC} 고정, 정비소는 토큰의 값, 임시 비밀번호 상태로 만든다. 아이디는 전체에서
     * 유일해 다른 정비소와 같아도 409 {@code CONFLICT}이고 계정은 만들지 않는다. 형식은 {@code @Pattern}·{@code @PasswordRule}이 이미 봤다.
     *
     * <p>LIMIT: 같은 아이디가 거의 동시에 오면 확인을 지나친 둘째가 {@code uk_staff_login_id} 위반으로 실패하는데, 그것도 409로 바꿔 준다.
     * 다른 제약 위반은 409로 바꾸지 않는다.
     */
    public StaffCreateResponse registerMechanic(LoginStaff owner, StaffCreateRequest request) {
        Staff saved = saveNewStaff(Staff.registerMechanic(
            owner.shopId(), request.loginId(), passwordEncoder.encode(request.temporaryPassword()), request.name()));
        AuditLog.ok(Event.STAFF_CREATED, AuditLog.staff(saved.getId()));
        return new StaffCreateResponse(saved.getId());
    }

    /** API 32 정비소 개설의 사장 계정 발급 ({@link OwnerAccountRegistrar}). 아이디 중복 처리는 정비사 발급(26)과 같은 곳을 쓴다. */
    @Override
    public long registerOwner(long shopId, String loginId, String name, String temporaryPassword) {
        return saveNewStaff(Staff.registerOwner(shopId, loginId, passwordEncoder.encode(temporaryPassword), name)).getId();
    }

    /** 아이디 중복이면 409 {@code CONFLICT}(사전 확인 + 동시 요청이 유니크 제약에 걸린 경우), 그 밖의 제약 위반은 그대로 던진다. */
    private Staff saveNewStaff(Staff staff) {
        if (staffRepository.existsByLoginId(staff.getLoginId())) {
            throw new BusinessException(ErrorCode.CONFLICT);
        }
        try {
            return staffRepository.saveAndFlush(staff);
        } catch (DataIntegrityViolationException e) {
            if (isLoginIdDuplicate(e)) {
                throw new BusinessException(ErrorCode.CONFLICT);
            }
            throw e;
        }
    }

    /** 아이디 중복({@code uk_staff_login_id})만 409다. 다른 제약 위반은 아이디 중복이 아니므로 그대로 던진다(08 0.3). */
    private static boolean isLoginIdDuplicate(DataIntegrityViolationException e) {
        for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
            String message = t.getMessage();
            if (message != null && message.contains(LOGIN_ID_UNIQUE)) {
                return true;
            }
        }
        return false;
    }

    /**
     * API 51 정비사 임시 비밀번호 재발급 (08 8.1 51, D-60 A09). 대상은 그 정비소의 정비사다 — 없거나 다른 정비소 계정은 404(X15), 사장 계정은
     * 400(사장 본인은 24, 사장 재발급은 서비스 관리자 35). 해시를 바꾸고 {@code password_change_required = true}라 그 정비사가 이미 받은 토큰도
     * 다음 요청부터 403 {@code PASSWORD_CHANGE_REQUIRED}다(0.6). 계정·기록·담당 예약은 그대로다.
     *
     * <p>비활성 정비사가 대상이면 400(필드 {@code staffId})으로 거절한다(08 8.1 51, 10장 7번) — 로그인할 수 없는 계정이라 재발급이 의미가 없고
     * 0.6에서 비활성이 먼저 막힌다.
     */
    public void resetMechanicPassword(LoginStaff owner, long staffId, StaffPasswordResetRequest request) {
        Staff target = staffRepository.findByIdAndShopId(staffId, owner.shopId())
            .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        if (target.getRole() == StaffRole.OWNER) {
            throw BusinessException.invalidField("staffId", "사장 계정은 여기서 재발급할 수 없습니다.");
        }
        if (!target.isActive()) {
            throw BusinessException.invalidField("staffId", "비활성화된 계정입니다.");
        }
        target.resetToTemporary(passwordEncoder.encode(request.temporaryPassword()));
        AuditLog.ok(Event.PASSWORD_RESET, AuditLog.staff(target.getId()));
    }
}
