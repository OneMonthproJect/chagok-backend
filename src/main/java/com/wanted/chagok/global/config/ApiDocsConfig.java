package com.wanted.chagok.global.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * API 문서(springdoc-openapi, Swagger UI) (#300). <b>기본은 꺼져 있다</b>.
 *
 * <ul>
 *   <li>켜는 법: 환경변수 {@code CHAGOK_API_DOCS_ENABLED=true}(로컬·시연 서버에서만). 운영 프로필({@code application-prod.yaml})은
 *       {@code CHAGOK_API_DOCS_ENABLED} 값과 관계없이 끈다(단 {@code SPRINGDOC_*} 환경변수를 직접 주면 그 값이 우선하므로 운영에서 쓰지 않는다). 꺼져 있으면 이 설정이 통째로 만들어지지 않고 문서 경로는 기존 규칙({@code anyRequest().denyAll()})대로 막힌다</li>
 *   <li>켜져 있을 때 여는 것은 문서 경로 세 개뿐이다. 이 체인은 문서 경로에만 걸리고({@code securityMatcher}) {@code /api/**} 권한 규칙은
 *       {@link SecurityConfig}가 그대로 본다. Swagger UI의 "Try it out"도 같은 토큰·같은 권한 규칙을 지난다</li>
 *   <li>문서 화면은 브라우저에서 스크립트·스타일을 써야 하므로 API 응답용 CSP({@code default-src 'none'}) 대신 같은 출처만 허용하는 CSP를
 *       이 경로에만 쓴다</li>
 * </ul>
 */
@Configuration
@ConditionalOnProperty(name = "springdoc.api-docs.enabled", havingValue = "true")
public class ApiDocsConfig {

    static final String[] DOC_PATHS = {"/v3/api-docs", "/v3/api-docs/**", "/swagger-ui.html", "/swagger-ui/**"};
    static final String DOCS_CSP = "default-src 'self'; img-src 'self' data:; style-src 'self' 'unsafe-inline'; frame-ancestors 'none'";

    @Bean
    @Order(0)
    public SecurityFilterChain apiDocsFilterChain(HttpSecurity http) throws Exception {
        http
            .securityMatcher(DOC_PATHS)
            .csrf(csrf -> csrf.disable())
            .httpBasic(basic -> basic.disable())
            .formLogin(form -> form.disable())
            .logout(logout -> logout.disable())
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .headers(headers -> headers.contentSecurityPolicy(csp -> csp.policyDirectives(DOCS_CSP)))
            .authorizeHttpRequests(auth -> auth.anyRequest().permitAll());
        return http.build();
    }

    @Bean
    public OpenAPI chagokOpenApi() {
        String bearer = "bearerAuth";
        return new OpenAPI()
            .info(new Info().title("차곡 API").version("develop")
                .description("명세 원본은 chagok-docs 08. 이 문서는 코드에서 만든 참고용이다. 로그인(01·02) 응답의 accessToken을 Authorize에 넣는다."))
            .components(new Components().addSecuritySchemes(bearer,
                new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")))
            .addSecurityItem(new SecurityRequirement().addList(bearer));
    }
}
