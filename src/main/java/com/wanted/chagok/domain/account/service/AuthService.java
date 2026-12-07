package com.wanted.chagok.domain.account.service;

import com.wanted.chagok.domain.account.dto.AdminLoginResponse;
import com.wanted.chagok.domain.account.dto.AdminLoginResponse.AdminInfo;
import com.wanted.chagok.domain.account.dto.LoginRequest;
import com.wanted.chagok.domain.account.dto.LoginResponse;
import com.wanted.chagok.domain.account.dto.MeResponse;
import com.wanted.chagok.domain.account.entity.PlatformAdmin;
import com.wanted.chagok.domain.account.entity.Staff;
import com.wanted.chagok.domain.account.repository.PlatformAdminRepository;
import com.wanted.chagok.domain.account.repository.StaffRepository;
import com.wanted.chagok.domain.account.service.LoginAttemptLimiter.AccountKey;
import com.wanted.chagok.domain.account.service.LoginAttemptLimiter.Scope;
import com.wanted.chagok.domain.shop.api.ShopReader;
import com.wanted.chagok.domain.shop.api.ShopRef;
import com.wanted.chagok.global.audit.AuditLog;
import com.wanted.chagok.global.audit.AuditLog.Actor;
import com.wanted.chagok.global.audit.AuditLog.Event;
import com.wanted.chagok.global.audit.AuditLog.Result;
import com.wanted.chagok.global.auth.JwtIssuer;
import com.wanted.chagok.global.auth.JwtIssuer.IssuedToken;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.auth.StaffRole;
import com.wanted.chagok.global.auth.TokenClaims;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 로그인(01·02)과 내 계정(03). 근거: 04 F-AUTH-01·02, 08 01~03.
 *
 * <p>로그인 실패는 {@code LOGIN_FAILED} 하나다. 아이디가 없는 경우와 비밀번호가 틀린 경우를 응답으로도, 응답 시간으로도
 * 구분하지 못하게 한다(아이디가 없어도 가짜 해시와 비교를 한 번 한다). 사장·정비사 아이디는 02로, 서비스 관리자 아이디는 01로
 * 로그인할 수 없다 — 표가 다르다(07 3.1·3.3). 비밀번호·토큰은 로그에 남기지 않는다.
 *
 * <p>로그인 시도 제한(D-97, 08 0.1): 형식 검증(400, Controller) → 접속 IP 기준(429) → 계정 기준(429, 제한 중이면 비밀번호를 확인하지 않음)
 * → 아이디·비밀번호. {@code LOGIN_FAILED}만 실패로 세고, 정지·비활성(비밀번호는 맞음)은 세지도 지우지도 않으며, 성공하면 지운다.
 * 규칙은 {@link LoginAttemptLimiter}.
 */
@Service
@Transactional(readOnly = true)
public class AuthService {

    private final StaffRepository staffRepository;
    private final PlatformAdminRepository platformAdminRepository;
    private final ShopReader shopReader;
    private final PasswordEncoder passwordEncoder;
    private final JwtIssuer jwtIssuer;
    private final AccountStatusService accountStatusService;
    private final TermsPolicy termsPolicy;
    private final LoginAttemptLimiter loginAttemptLimiter;
    /** 없는 아이디일 때도 같은 비용의 비교를 하려고 쓰는 가짜 해시. 어떤 계정과도 맞지 않는다. */
    private final String dummyHash;

    public AuthService(StaffRepository staffRepository, PlatformAdminRepository platformAdminRepository,
        ShopReader shopReader, PasswordEncoder passwordEncoder, JwtIssuer jwtIssuer,
        AccountStatusService accountStatusService, TermsPolicy termsPolicy, LoginAttemptLimiter loginAttemptLimiter) {
        this.staffRepository = staffRepository;
        this.platformAdminRepository = platformAdminRepository;
        this.shopReader = shopReader;
        this.passwordEncoder = passwordEncoder;
        this.jwtIssuer = jwtIssuer;
        this.accountStatusService = accountStatusService;
        this.termsPolicy = termsPolicy;
        this.loginAttemptLimiter = loginAttemptLimiter;
        this.dummyHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    /**
     * API 01. {@code clientIp}는 서버가 받은 연결 주소(요청 헤더 값이 아님).
     *
     * <p>트랜잭션 없이 돈다(NOT_SUPPORTED): BCrypt 비교(약 70ms)를 DB 커넥션을 쥔 채 하면 동시 로그인이 풀(기본 10)을 말려 다른 요청이
     * 커넥션을 기다린다. 조회는 Repository 호출마다 짧은 읽기 트랜잭션으로 끝난다. 측정: 전에는 로그인 71ms 중 98.5%가 커넥션 사용 중
     * ({@code LoginConnectionHoldDbTest}, #278).
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public LoginResponse login(LoginRequest request, String clientIp) {
        loginAttemptLimiter.checkIp(clientIp);
        Staff staff = staffRepository.findByLoginId(request.loginId()).orElse(null);
        String unknownKey = unknownKey(staffRepository.collationKeyOf(request.loginId()), request.loginId());
        AccountKey key = AccountKey.of(Scope.STAFF, staff == null ? null : staff.getId(), unknownKey);
        loginAttemptLimiter.checkAccount(key);
        if (!passwordMatches(request.password(), staff == null ? null : staff.getPasswordHash())) {
            loginAttemptLimiter.recordFailure(key);
            // 감사 로그(D-97 S2): 있는 계정이면 target=staff:{id}, 없는 아이디는 target=-. loginId·비밀번호는 남기지 않는다
            AuditLog.log(Event.LOGIN_FAILED, Result.FAILED, Actor.ANONYMOUS,
                staff == null ? AuditLog.NONE : AuditLog.staff(staff.getId()), ErrorCode.LOGIN_FAILED.name());
            throw new BusinessException(ErrorCode.LOGIN_FAILED);
        }
        ShopRef shop = shopOf(staff);
        // 정지된 정비소의 새 로그인은 막는다(비밀번호가 맞은 뒤에만 알려 준다 — 계정 존재 여부를 응답으로 구분하지 못하게). 이미 받은 토큰은 요청마다 {@link AccountStatusService}가 막는다 (08 0.6, POL-15)
        if (shop.suspended()) {
            AuditLog.log(Event.LOGIN_FAILED, Result.FAILED, Actor.ANONYMOUS, AuditLog.staff(staff.getId()), ErrorCode.SHOP_SUSPENDED.name());
            throw new BusinessException(ErrorCode.SHOP_SUSPENDED);
        }
        // 비활성 정비사(F-STF-01)도 비밀번호가 맞은 뒤에만 알려 준다. 정비소 정지가 먼저다(08 01 에러 순서)
        if (!staff.isActive()) {
            AuditLog.log(Event.LOGIN_FAILED, Result.FAILED, Actor.ANONYMOUS, AuditLog.staff(staff.getId()), ErrorCode.ACCOUNT_INACTIVE.name());
            throw new BusinessException(ErrorCode.ACCOUNT_INACTIVE);
        }
        loginAttemptLimiter.recordSuccess(key);
        IssuedToken token = jwtIssuer.issueForStaff(staff.getId(), staff.getShopId(), staff.getRole());
        LoginResponse response = new LoginResponse(token.accessToken(), LoginResponse.BEARER, token.expiresInSeconds(), toMe(staff, shop));
        AuditLog.log(Event.LOGIN_SUCCESS, Result.OK, Actor.staff(staff.getId(), staff.getRole().name(), staff.getShopId()),
            AuditLog.NONE, AuditLog.NONE);
        return response;
    }

    /** API 02. 토큰에 shopId가 없다 (07 I-5). 로그인 시도 제한은 01과 같고 계정 기록은 따로 센다 (08 02). */
    @Transactional(propagation = Propagation.NOT_SUPPORTED) // 01과 같은 이유(BCrypt 동안 커넥션을 쥐지 않는다, #278)
    public AdminLoginResponse adminLogin(LoginRequest request, String clientIp) {
        loginAttemptLimiter.checkIp(clientIp);
        PlatformAdmin admin = platformAdminRepository.findByLoginId(request.loginId()).orElse(null);
        String unknownKey = unknownKey(platformAdminRepository.collationKeyOf(request.loginId()), request.loginId());
        AccountKey key = AccountKey.of(Scope.ADMIN, admin == null ? null : admin.getId(), unknownKey);
        loginAttemptLimiter.checkAccount(key);
        if (!passwordMatches(request.password(), admin == null ? null : admin.getPasswordHash())) {
            loginAttemptLimiter.recordFailure(key);
            AuditLog.log(Event.LOGIN_FAILED, Result.FAILED, Actor.ANONYMOUS,
                admin == null ? AuditLog.NONE : AuditLog.admin(admin.getId()), ErrorCode.LOGIN_FAILED.name());
            throw new BusinessException(ErrorCode.LOGIN_FAILED);
        }
        loginAttemptLimiter.recordSuccess(key);
        IssuedToken token = jwtIssuer.issueForAdmin(admin.getId());
        AdminLoginResponse response = new AdminLoginResponse(token.accessToken(), LoginResponse.BEARER, token.expiresInSeconds(),
            new AdminInfo(admin.getId(), admin.getName(), TokenClaims.ADMIN_ROLE));
        AuditLog.log(Event.LOGIN_SUCCESS, Result.OK, Actor.admin(admin.getId()), AuditLog.NONE, AuditLog.NONE);
        return response;
    }

    /**
     * API 03. 계정은 토큰의 staffId·shopId로만 찾는다(요청 값 없음). 토큰은 유효한데 계정이 없으면 다시 로그인하게 401로 답한다.
     * 근거: 08 0.6 표 1행 "토큰의 staffId에 해당하는 staff 행이 없음 → 401 AUTH_REQUIRED". 0.6은 P1 계정 상태 확인이지만
     * 이 경우의 응답은 같아서 P0의 03에도 같은 응답을 쓴다 (비활성·비밀번호 변경·약관 상태 확인은 P1).
     */
    public MeResponse me(LoginStaff login) {
        Staff staff = staffRepository.findByIdAndShopId(login.staffId(), login.shopId())
            .orElseThrow(() -> new BusinessException(ErrorCode.AUTH_REQUIRED));
        return toMe(staff, shopOf(staff));
    }

    /** staff.shop_id는 shop을 가리키는 FK라 정비소가 없을 수 없다. 없다면 데이터 이상이므로 서버 오류다. */
    private ShopRef shopOf(Staff staff) {
        return shopReader.findById(staff.getShopId()).orElseThrow(() -> new BusinessException(ErrorCode.INTERNAL_ERROR));
    }

    /** 01·03이 같은 모양이다. P1 계정 상태 필드는 판정을 {@link AccountStatusService} 한 곳에서 가져온다 (08 03, 0.6). */
    private MeResponse toMe(Staff staff, ShopRef shop) {
        boolean termsRequired = accountStatusService.termsAgreementRequired(staff);
        return new MeResponse(staff.getId(), staff.getName(), staff.getRole(), staff.getShopId(), shop.name(),
            staff.isPasswordChangeRequired(), termsRequired, termsRequired ? termsPolicy.currentVersion() : null,
            staff.getRole() == StaffRole.OWNER && !shop.profileCompleted());
    }

    /**
     * 없는 아이디의 제한 키: DB가 같은 아이디로 보는 값은 같은 키(08 0.1). 있는 계정일 때도 DB에 묻는다 — 조회 횟수가 같아야 응답 시간으로
     * 계정 존재가 드러나지 않는다. DB가 바꾸지 못한 입력(NULL)은 받은 값 그대로 센다.
     */
    private static String unknownKey(String collationKey, String loginId) {
        return collationKey != null ? collationKey : loginId;
    }

    private boolean passwordMatches(String rawPassword, String storedHash) {
        boolean hasAccount = storedHash != null;
        boolean matched = passwordEncoder.matches(rawPassword, hasAccount ? storedHash : dummyHash);
        return hasAccount && matched;
    }
}
