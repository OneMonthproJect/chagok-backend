package com.wanted.chagok.global.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 요청마다 ID를 붙여 그 요청의 모든 로그 줄에 남긴다 (CONVENTIONS 6장: 요청 ID·URL·상태·처리 시간).
 *
 * <ul>
 *   <li>ID는 서버가 만든다(UUID). 요청 헤더로 온 값은 믿지 않는다 — 로그 위조·주입을 막는다</li>
 *   <li>보안 필터보다 먼저 돈다(가장 높은 순서). 그래서 401·403으로 끝난 요청도 같은 ID로 남는다</li>
 *   <li>요청 끝 한 줄: 메서드·경로·상태·처리 시간. <b>쿼리스트링은 남기지 않는다</b>(검색어에 연락처·이름이 들어감, 05 POL-38),
 *       {@code Authorization} 헤더도 남기지 않는다</li>
 *   <li>응답 헤더로 내보내지 않는다(08에 없음)</li>
 *   <li>(개선 스터디 영역 5) 끝 줄에 그 요청의 SQL 문장 수 {@code sql=N}을 붙인다({@link SqlStatementCounter}, 개수만 — 내용은 남기지 않음).
 *       기준 시간·문장 수를 넘으면 같은 줄을 WARN과 {@code SLOW}로 남긴다</li>
 * </ul>
 *
 * <p>로그 패턴은 {@code application.yaml}의 {@code logging.pattern.level}이 {@code %X{requestId}}를 붙인다.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestIdFilter extends OncePerRequestFilter {

    public static final String MDC_KEY = "requestId";

    private static final Logger log = LoggerFactory.getLogger(RequestIdFilter.class);

    private long slowMs = 1000;
    private int slowSqlCount = 50;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
        throws ServletException, IOException {
        long start = System.nanoTime();
        MDC.put(MDC_KEY, UUID.randomUUID().toString());
        SqlStatementCounter.begin();
        try {
            chain.doFilter(request, response);
        } finally {
            long elapsedMs = (System.nanoTime() - start) / 1_000_000;
            int sql = SqlStatementCounter.end();
            // 앞부분(메서드·경로·상태·시간)은 그대로 두고 SQL 문장 수만 덧붙인다 — 기존 로그 검색이 그대로 맞는다
            if (elapsedMs >= slowMs || sql >= slowSqlCount) {
                // 느린 요청: 같은 줄을 WARN으로 남겨 레벨만으로 걸러 볼 수 있게 한다. 시간이 문제인지(sql 적음)·쿼리 수가 문제인지(sql 많음) 한 줄로 가린다
                log.warn("{} {} {} {}ms sql={} SLOW(>={}ms or sql>={})", request.getMethod(), request.getRequestURI(), response.getStatus(),
                    elapsedMs, sql, slowMs, slowSqlCount);
            } else {
                log.info("{} {} {} {}ms sql={}", request.getMethod(), request.getRequestURI(), response.getStatus(), elapsedMs, sql);
            }
            MDC.remove(MDC_KEY);
        }
    }

    /** 느린 요청 기준 시간(ms). 기본 1000. 환경변수 {@code CHAGOK_OBSERVABILITY_SLOW_REQUEST_MS}로 바꾼다. */
    @Value("${chagok.observability.slow-request-ms:1000}")
    void setSlowMs(long slowMs) {
        this.slowMs = slowMs;
    }

    /** 요청 하나의 SQL 문장 수 기준. 기본 50(e3f77bb 측정에서 가장 많은 API — 리포트 — 가 39). 넘으면 N+1·반복 조회를 의심한다. */
    @Value("${chagok.observability.slow-sql-count:50}")
    void setSlowSqlCount(int slowSqlCount) {
        this.slowSqlCount = slowSqlCount;
    }
}
