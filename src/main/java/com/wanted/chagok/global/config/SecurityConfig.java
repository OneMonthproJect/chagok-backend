package com.wanted.chagok.global.config;

import com.wanted.chagok.global.auth.AccountStatusFilter;
import com.wanted.chagok.global.auth.AccountStatusReader;
import com.wanted.chagok.global.auth.JwtVerification;
import com.wanted.chagok.global.auth.SecurityErrorResponder;
import jakarta.servlet.DispatcherType;
import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.AndRequestMatcher;
import org.springframework.security.web.util.matcher.DispatcherTypeRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import tools.jackson.databind.json.JsonMapper;

/**
 * URL 권한 규칙은 이 파일 한 곳 (06 5장, CONVENTIONS 8장 "기본 거부").
 *
 * <ol>
 *   <li>{@code GET /actuator/health} — 공개</li>
 *   <li>{@code POST /api/auth/login}(01)·{@code POST /api/admin/auth/login}(02) — 공개. 이 두 경로·POST만이고,
 *       {@code /api/admin/**}보다 먼저 둔다(순서가 바뀌면 관리자 로그인이 403이 된다)</li>
 *   <li>{@code HEAD /api/**} — 모두 거부. Spring MVC가 HEAD를 GET 핸들러에 연결하므로, GET에만 건 사장 전용 규칙을 HEAD가 지나가지 못하게
 *       {@code /api/admin/**}보다 먼저 둔다(#274)</li>
 *   <li>{@code /api/admin/**} — 서비스 관리자(ADMIN)만. {@code /api/**}보다 먼저 둔다(순서가 바뀌면 관리자 API가 정비소 계정에 열린다)</li>
 *   <li>{@code /api/**} — 사장·정비사(OWNER·MECHANIC). 서비스 관리자 토큰은 403 (08 X9)</li>
 *   <li>그 밖 — 모두 거부. <b>새 API 경로는 여기 등록하지 않으면 닫혀 있다</b></li>
 * </ol>
 *
 * <p>로그인 API는 토큰이 필요 없으므로, 로그인 요청에 붙어 온 {@code Authorization} 헤더는 읽지 않는다. 읽으면 화면이 남겨 둔
 * 만료된 토큰 때문에 로그인 자체가 401로 막힌다. P1 사장 전용 경로는 그 API가 생기는 이슈(P1)에서 더한다.
 * 인증 실패 401·권한 부족 403의 본문은 {@link SecurityErrorResponder}.
 *
 * <p>응답 보안 헤더·CORS (08 0.1, D-97): Spring Security 기본 헤더(nosniff·frame DENY·no-store)에 CSP·Referrer-Policy·Permissions-Policy를
 * 더한다. HSTS는 {@code chagok.security.hsts-enabled}(운영 프로필 {@code prod}만 true)일 때 HTTPS 요청에만. CORS는 기본으로 켜지 않고,
 * {@code chagok.cors.allowed-origins}에 출처가 있을 때만 그 출처에 열어 준다(자격 정보 없음).
 */
@Configuration
public class SecurityConfig {

    /** 토큰 없이 부를 수 있는 로그인 API (08 01·02). 이 목록과 메서드(POST)만 공개한다. */
    private static final String[] LOGIN_PATHS = {"/api/auth/login", "/api/admin/auth/login"};

    /** 로그인 요청의 {@code Authorization} 헤더는 무시하고, 그 밖의 요청은 기본 방식({@code Bearer})으로 읽는다. */
    private static BearerTokenResolver ignoreTokenOnLogin() {
        DefaultBearerTokenResolver defaultResolver = new DefaultBearerTokenResolver();
        RequestMatcher loginRequest = new OrRequestMatcher(Arrays.stream(LOGIN_PATHS)
            .map(path -> (RequestMatcher) PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, path))
            .toList());
        return request -> loginRequest.matches(request) ? null : defaultResolver.resolve(request);
    }

    /** API 응답 CSP (08 0.1). JSON만 내보내므로 어떤 자원도 불러오지 않고 액자(frame) 안에 넣을 수 없게 한다. */
    static final String API_CSP = "default-src 'none'; frame-ancestors 'none'";
    /** 08 0.1 Permissions-Policy. */
    static final String PERMISSIONS_POLICY = "camera=(), microphone=(), geolocation=()";
    /** HSTS 1년, 하위 도메인은 배포 도메인이 정해지기 전이라 넣지 않는다 (08 0.1). */
    static final long HSTS_MAX_AGE_SECONDS = 31_536_000L;

    /**
     * 쉼표로 받은 허용 출처. 비어 있으면 CORS를 켜지 않는다(지금처럼 다른 출처 차단). 모든 출처({@code *}, 와일드카드)와 {@code null}
     * 출처(파일·샌드박스 iframe)는 설정 실수로 보고 앱을 띄우지 않는다 — 출처를 하나씩 적는다(chagok-backend#201 PM 사후 리뷰).
     * 출처 모양(「스킴://호스트(:포트)」, 경로·끝 슬래시 없음)이 아니면 브라우저의 {@code Origin}과 조용히 맞지 않으므로 이것도 기동 때 막는다
     * (chagok-backend#215 PM 리뷰).
     */
    static List<String> allowedOrigins(String[] configured) {
        List<String> origins = configured == null ? List.of()
            : Arrays.stream(configured).map(String::trim).filter(origin -> !origin.isEmpty()).distinct().toList();
        for (String origin : origins) {
            if (origin.contains("*") || origin.equalsIgnoreCase("null")) {
                throw new IllegalArgumentException("chagok.cors.allowed-origins에 모든 출처(*)나 null 출처를 넣을 수 없다: " + origin);
            }
            if (!ORIGIN.matcher(origin).matches()) {
                throw new IllegalArgumentException("chagok.cors.allowed-origins의 출처는 「https://호스트(:포트)」 모양이어야 한다(경로·끝 슬래시 없음): " + origin);
            }
        }
        return origins;
    }

    /** 브라우저가 보내는 {@code Origin} 모양: 스킴(http·https) + 호스트(이름 또는 [IPv6]) + 선택 포트. */
    private static final Pattern ORIGIN = Pattern.compile("https?://([A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)*|\\[[0-9A-Fa-f:]+\\])(:\\d{1,5})?");

    private static UrlBasedCorsConfigurationSource corsSource(List<String> origins) {
        CorsConfiguration cors = new CorsConfiguration();
        cors.setAllowedOrigins(origins);
        cors.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE"));
        cors.setAllowedHeaders(List.of("Authorization", "Content-Type"));
        // 429의 남은 시간(08 0.1 ③)을 다른 출처 화면도 읽게 한다
        cors.setExposedHeaders(List.of(HttpHeaders.RETRY_AFTER));
        cors.setAllowCredentials(false);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", cors);
        return source;
    }

    /** ERROR 디스패치 + {@code /error}. 오류 페이지가 늘어나도 자동으로 열리지 않게 경로도 함께 본다. */
    private static RequestMatcher errorDispatchOfErrorPath() {
        return new AndRequestMatcher(
            new DispatcherTypeRequestMatcher(DispatcherType.ERROR),
            PathPatternRequestMatcher.withDefaults().matcher("/error"));
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, JwtDecoder jwtDecoder,
        SecurityErrorResponder errorResponder, AccountStatusReader accountStatusReader,
        @Value("${chagok.security.hsts-enabled:false}") boolean hstsEnabled,
        @Value("${chagok.cors.allowed-origins:}") String[] corsAllowedOrigins) throws Exception {
        http
            .csrf(csrf -> csrf.disable())
            .httpBasic(basic -> basic.disable())
            .formLogin(form -> form.disable())
            .logout(logout -> logout.disable())
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .headers(headers -> headers
                .contentSecurityPolicy(csp -> csp.policyDirectives(API_CSP))
                .referrerPolicy(referrer -> referrer.policy(ReferrerPolicy.NO_REFERRER))
                .permissionsPolicyHeader(permissions -> permissions.policy(PERMISSIONS_POLICY))
                .httpStrictTransportSecurity(hsts -> {
                    if (hstsEnabled) {
                        hsts.includeSubDomains(false).maxAgeInSeconds(HSTS_MAX_AGE_SECONDS);
                    } else {
                        hsts.disable();
                    }
                }))
            .authorizeHttpRequests(auth -> auth
                // 컨테이너가 오류를 /error로 넘기는 ERROR 디스패치만 연다(경로도 /error일 때만). 막으면 원래 상태 코드(400 등)가 401·403으로 바뀐다 (#17).
                // /error를 직접 부르는 요청(REQUEST 디스패치)은 아래 anyRequest().denyAll()이 그대로 막는다.
                .requestMatchers(errorDispatchOfErrorPath()).permitAll()
                .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                .requestMatchers(HttpMethod.POST, LOGIN_PATHS).permitAll()
                // 정비소·관리자 API는 HEAD를 받지 않는다(08 API 번호표에 HEAD 호출이 없고 CORS 허용 메서드에도 없다). Spring MVC는 HEAD를 GET 핸들러에 연결하므로,
                // 아래 사장 전용 규칙처럼 GET에만 건 규칙은 HEAD가 지나가 정비사 토큰으로 사장 전용 핸들러가 실행된다(#274).
                // 규칙이 늘어도 같은 구멍이 생기지 않게 /api/** 전체를 먼저 막는다(토큰 없음 401, 토큰이 있으면 403). /api/** 밖은 바꾸지 않는다
                .requestMatchers(HttpMethod.HEAD, "/api/**").denyAll()
                .requestMatchers("/api/admin/**").hasRole("ADMIN")
                // 52 약관 동의는 사장만(정비사에게는 필수 동의가 없다, D-61). /api/** 규칙보다 먼저 둔다
                .requestMatchers(HttpMethod.POST, "/api/me/terms-agreement").hasRole("OWNER")
                .requestMatchers(HttpMethod.POST, "/api/staff/*/deactivate").hasRole("OWNER")
                // 27 항목 기준표 수정은 사장만. /api/** 규칙보다 먼저 둔다
                .requestMatchers(HttpMethod.PATCH, "/api/items/*").hasRole("OWNER")
                // 56 새 항목 추가도 사장만(P1-보완 03-4, chagok-docs#316 ①). /api/** 규칙보다 먼저 둔다
                .requestMatchers(HttpMethod.POST, "/api/items").hasRole("OWNER")
                // 57·58 운영 지원(브리핑·운영 분석)은 사장만(P1-보완 04, chagok-docs#315 ⑯). /api/** 규칙보다 먼저 둔다
                .requestMatchers("/api/insights/**").hasRole("OWNER")
                .requestMatchers(HttpMethod.GET, "/api/staff").hasRole("OWNER")
                .requestMatchers(HttpMethod.POST, "/api/staff", "/api/staff/*/password-reset").hasRole("OWNER")
                // 43~47 고객·차량 비활성화·활성화·삭제는 사장만(정비사 403 FORBIDDEN, 08 8.5·K8). /api/** 규칙보다 먼저 둔다
                .requestMatchers(HttpMethod.POST, "/api/customers/*/deactivate", "/api/customers/*/activate",
                    "/api/vehicles/*/deactivate", "/api/vehicles/*/activate").hasRole("OWNER")
                .requestMatchers(HttpMethod.DELETE, "/api/customers/*").hasRole("OWNER")
                // 48 보관 기간 경과 고객 목록·49 익명화도 사장만(정비사 403 FORBIDDEN, 08 8.4·K8). /api/** 규칙보다 먼저 둔다
                .requestMatchers(HttpMethod.GET, "/api/customers/retention-due").hasRole("OWNER")
                .requestMatchers(HttpMethod.POST, "/api/customers/*/anonymize").hasRole("OWNER")
                // 77~81 부품 등록·수정·사용 안 함·다시 쓰기·입출고는 사장만(정비사 403, chagok-docs#335 E4 계약 4장). 75·76·82 조회는 /api/** 규칙
                .requestMatchers(HttpMethod.POST, "/api/parts", "/api/parts/*/deactivate", "/api/parts/*/activate",
                    "/api/parts/*/movements").hasRole("OWNER")
                .requestMatchers(HttpMethod.PATCH, "/api/parts/*").hasRole("OWNER")
                // 62~65 문자 템플릿(조회·수정·되돌리기·미리보기)은 사장만(정비사 403 FORBIDDEN, P2-A2). 문자 초안 28은 둘 다. /api/** 규칙보다 먼저 둔다
                .requestMatchers("/api/message-templates/**").hasRole("OWNER")
                // P2-E1 68 사업장정보 저장·70 운영시간 저장·71·72 임시 휴무·73 주소 검색은 사장만(정비사 403, chagok-docs#335 E1 계약 2장).
                // 67·69 조회는 아래 /api/** 규칙(사장·정비사). /api/** 규칙보다 먼저 둔다
                .requestMatchers(HttpMethod.PUT, "/api/shop/profile", "/api/shop/business-hours").hasRole("OWNER")
                .requestMatchers(HttpMethod.POST, "/api/shop/closures").hasRole("OWNER")
                .requestMatchers(HttpMethod.DELETE, "/api/shop/closures/*").hasRole("OWNER")
                .requestMatchers(HttpMethod.GET, "/api/shop/address-search").hasRole("OWNER")
                .requestMatchers("/api/**").hasAnyRole("OWNER", "MECHANIC")
                .anyRequest().denyAll())
            .oauth2ResourceServer(oauth -> oauth
                .bearerTokenResolver(ignoreTokenOnLogin())
                .jwt(jwt -> jwt
                    .decoder(jwtDecoder)
                    .jwtAuthenticationConverter(JwtVerification.authenticationConverter()))
                .authenticationEntryPoint(errorResponder)
                .accessDeniedHandler(errorResponder))
            .exceptionHandling(ex -> ex
                .authenticationEntryPoint(errorResponder)
                .accessDeniedHandler(errorResponder))
            // 계정 상태 확인(08 0.6): 토큰 검증 뒤, 역할·경로 규칙(AuthorizationFilter) 앞. 빈이 아니라 new로 만들어 두 번 돌지 않게 한다 (D-79)
            .addFilterAfter(new AccountStatusFilter(accountStatusReader, errorResponder), BearerTokenAuthenticationFilter.class);
        List<String> origins = allowedOrigins(corsAllowedOrigins);
        if (!origins.isEmpty()) {
            http.cors(cors -> cors.configurationSource(corsSource(origins)));
        }
        return http.build();
    }

    /** 키는 {@code JWT_SECRET} 환경변수(application.yaml {@code chagok.jwt.secret}). 없거나 32바이트 미만이면 기동 실패. */
    @Bean
    public JwtDecoder jwtDecoder(@Value("${chagok.jwt.secret}") String secret, Clock clock) {
        return JwtVerification.decoder(secret, clock);
    }

    @Bean
    public SecurityErrorResponder securityErrorResponder(JsonMapper jsonMapper) {
        return new SecurityErrorResponder(jsonMapper);
    }
}
