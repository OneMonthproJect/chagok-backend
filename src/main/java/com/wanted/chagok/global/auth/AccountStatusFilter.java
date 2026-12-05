package com.wanted.chagok.global.auth;

import com.wanted.chagok.global.audit.AuditLog;
import com.wanted.chagok.global.audit.AuditLog.Event;
import com.wanted.chagok.global.audit.AuditLog.Result;
import com.wanted.chagok.global.error.ErrorCode;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 보호된 정비소 API 요청마다 계정 상태를 확인한다 (08 0.6, 11 3.3.1, chagok-docs#207 (가), D-60~D-62, D-79). 인증이 끝난 뒤(토큰 검증),
 * 역할·경로 권한 규칙({@code SecurityConfig}의 URL 규칙) <b>앞에서</b> 돈다. 그래서 임시 비밀번호·약관 동의 전·비활성 상태의 계정이 사장 전용
 * API를 불러도 {@code FORBIDDEN}이 아니라 상태 코드가 나간다(08 0.6, 06 2.1).
 *
 * <p>{@code SecurityConfig}가 {@code new}로 만들어 {@code BearerTokenAuthenticationFilter} 뒤에 넣는다. 빈으로 등록하지 않으므로 서블릿
 * 필터로 두 번 돌지 않는다. 상태 판정은 {@link AccountStatusReader}(구현은 {@code account})가 하고, 이 필터는 결과를 응답 코드로 바꾸는
 * 일과 <b>상태별로 열어 둘 API 표</b> 한 곳만 맡는다.
 *
 * <p>건너뛰는 요청(DB를 읽지 않는다, 형상관리 조건 ①): Security 규칙과 같은 매처로 {@code /api/**} 밖(로그인 경로가 아닌 {@code /actuator/health} 등), {@code /api/admin/**}
 * (08 0.6, X18 — 계정 상태와 관계없이 역할 규칙이 403 {@code FORBIDDEN}), 인증이 없는 요청(로그인), 서비스 관리자 토큰(정비소 API는 역할 규칙이
 * 403으로 막는다).
 *
 * <p>정비소 정지({@code SHOP_SUSPENDED})도 여기서 막는다. 정지 전에 받은 토큰도 요청마다 정비소 상태를 읽어 403으로 거부하고, 재개하면 같은
 * 토큰이 다시 통한다(05 POL-15, chagok-docs#323). 판정은 {@code account}가 하고 이 필터는 응답 코드만 정한다.
 */
public class AccountStatusFilter extends OncePerRequestFilter {

    /** 임시 비밀번호 상태에서 열어 두는 API: 03 {@code GET /api/me}, 24 {@code POST /api/me/password}. */
    private static final Set<String> ALLOWED_WHILE_PASSWORD_CHANGE_REQUIRED = Set.of("GET /api/me", "POST /api/me/password");

    /** 약관 동의 전 사장에게 열어 두는 API: 위 둘에 52 {@code POST /api/me/terms-agreement}. */
    private static final Set<String> ALLOWED_WHILE_TERMS_REQUIRED =
        Set.of("GET /api/me", "POST /api/me/password", "POST /api/me/terms-agreement");

    /**
     * 사업장 필수정보 미완료 사장에게 열어 두는 API (P2-E1, 08 0.6 새 5번): 03, 67·68 사업장정보, 69·70 운영시간, 73 주소 검색.
     * 임시 휴무(71·72)·비밀번호 변경(24)은 완료 뒤에 쓴다(계약 3장 표).
     */
    private static final Set<String> ALLOWED_WHILE_SHOP_PROFILE_REQUIRED = Set.of("GET /api/me",
        "GET /api/shop/profile", "PUT /api/shop/profile", "GET /api/shop/business-hours", "PUT /api/shop/business-hours",
        "GET /api/shop/address-search");

    /** 정비소 API({@code /api/**})와 그 안의 관리자 API({@code /api/admin/**}) — {@code SecurityConfig} 규칙과 같은 매처 */
    private static final RequestMatcher SHOP_API = PathPatternRequestMatcher.withDefaults().matcher("/api/**");
    private static final RequestMatcher ADMIN_API = PathPatternRequestMatcher.withDefaults().matcher("/api/admin/**");

    private final AccountStatusReader accountStatusReader;
    private final SecurityErrorResponder errorResponder;

    public AccountStatusFilter(AccountStatusReader accountStatusReader, SecurityErrorResponder errorResponder) {
        this.accountStatusReader = accountStatusReader;
        this.errorResponder = errorResponder;
    }

    /**
     * 정비소 API인지는 {@code SecurityConfig}의 URL 규칙과 <b>같은 매처</b>({@link PathPatternRequestMatcher}, 디코딩한 경로)로 판단한다
     * (chagok-backend#258). 원문 경로로 판단하면 {@code /api}를 인코딩한 요청이 이 필터만 건너뛰고 Security·MVC는 디코딩한 경로로 컨트롤러까지
     * 보낸다. 요청 charset을 따르는 디코딩(예: {@code UrlPathHelper})도 쓰지 않는다 — Security와 같은 매처라야 해석이 갈리지 않는다.
     * 허용 목록 비교는 아래 {@link #pathOf}(원문)를 그대로 써서 인코딩 변형을 열어 주지 않는다.
     */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !SHOP_API.matches(request) || ADMIN_API.matches(request);
    }

    /** 컨텍스트 경로를 뺀 요청 경로(디코딩 전 원문). 허용 목록과 정확히 비교할 때만 쓴다 — 인코딩·대소문자·끝 슬래시 변형은 목록과 달라 막힌다. */
    private static String pathOf(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String context = request.getContextPath();
        return context != null && !context.isEmpty() && uri.startsWith(context) ? uri.substring(context.length()) : uri;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
        throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof LoginStaff staff)) {
            chain.doFilter(request, response); // 인증 없음(로그인)·서비스 관리자 토큰은 DB를 읽지 않고 통과 — 권한은 URL 규칙이 정한다
            return;
        }
        AccountStatus status = accountStatusReader.read(staff.staffId());
        ErrorCode rejection = rejectionOf(status, request.getMethod() + " " + pathOf(request));
        if (rejection == null) {
            chain.doFilter(request, response);
            return;
        }
        // 감사 로그(D-97 S2): 비활성·정지·행 없음(401)만. 임시 비밀번호·약관 동의 전·사업장정보 미완료 403은 정상 온보딩 흐름이라 남기지 않는다
        if (rejection == ErrorCode.ACCOUNT_INACTIVE || rejection == ErrorCode.SHOP_SUSPENDED || rejection == ErrorCode.AUTH_REQUIRED) {
            AuditLog.rejected(Event.STATUS_BLOCKED, Result.DENIED, AuditLog.NONE, rejection.name());
        }
        errorResponder.respond(response, rejection);
    }

    /** 통과하면 null, 막으면 08 0.6의 응답 코드. 상태별 허용 API는 이 메서드와 위 세 표 한 곳에만 있다. */
    private static ErrorCode rejectionOf(AccountStatus status, String methodAndPath) {
        return switch (status) {
            case OK -> null;
            case NOT_FOUND -> ErrorCode.AUTH_REQUIRED;
            case SHOP_SUSPENDED -> ErrorCode.SHOP_SUSPENDED;
            case INACTIVE -> ErrorCode.ACCOUNT_INACTIVE;
            case PASSWORD_CHANGE_REQUIRED ->
                ALLOWED_WHILE_PASSWORD_CHANGE_REQUIRED.contains(methodAndPath) ? null : ErrorCode.PASSWORD_CHANGE_REQUIRED;
            case TERMS_AGREEMENT_REQUIRED ->
                ALLOWED_WHILE_TERMS_REQUIRED.contains(methodAndPath) ? null : ErrorCode.TERMS_AGREEMENT_REQUIRED;
            case SHOP_PROFILE_REQUIRED ->
                ALLOWED_WHILE_SHOP_PROFILE_REQUIRED.contains(methodAndPath) ? null : ErrorCode.SHOP_PROFILE_REQUIRED;
        };
    }
}
