package com.wanted.chagok.global.web;

import com.wanted.chagok.global.auth.SecurityErrorResponder;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.global.error.RequestBodyTooLargeException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

/**
 * 요청 본문 상한 (08 0.1, D-97). 기본 1MB({@code chagok.request.max-body-bytes}).
 *
 * <ul>
 *   <li>{@code Content-Length}가 상한을 넘으면 본문을 읽지 않고 바로 400 {@code INVALID_INPUT}(fieldErrors 빈 배열, 08 0.2 「본문을 읽을 수 없음」과 같음)</li>
 *   <li>길이를 모르는 본문(chunked)은 읽는 만큼 세다가 넘는 순간 {@link RequestBodyTooLargeException} → 전역 처리기가 같은 400</li>
 * </ul>
 *
 * <p>보안 필터 체인(order -100) <b>다음</b>에 돈다(order 0). 그래서 이 400에도 응답 보안 헤더(08 0.1)가 붙고, 토큰이 필요한 경로의 큰 요청은
 * 먼저 401이다. 어느 경우든 본문은 읽지 않는다(보안 필터는 본문을 읽지 않음, chagok-backend#200 계약 점검 1).
 *
 * <p>LIMIT: 길이를 모르는 본문은 읽을 때만 센다. 본문을 읽지 않는 요청(GET 등)에 붙은 큰 chunked 본문은 400 없이 그대로 처리되지만,
 * 읽지 않으므로 자원을 쓰지 않는다(계약 점검 4). 컨테이너의 연결·헤더 한도는 그대로다. 길이를 모르는 form·multipart 본문은
 * 컨테이너가 {@code getParameter}·{@code getParts}로 직접 읽어 이 래퍼를 거치지 않는다 — 그쪽은 Tomcat {@code maxPostSize}·multipart 설정이
 * 막는다(지금 API는 JSON만 받는다, chagok-backend#201 PM 사후 리뷰).
 */
@Component
@Order(0)
public class RequestBodyLimitFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RequestBodyLimitFilter.class);

    private final long maxBytes;
    private final SecurityErrorResponder errorResponder;

    /** 오류 JSON은 보안 필터와 같은 {@link SecurityErrorResponder}로 쓴다(같은 모양, 중복 코드 없음). 빈이 아니라 new — 보안 설정 없이 뜨는 시험에서도 필요 없게 */
    public RequestBodyLimitFilter(@Value("${chagok.request.max-body-bytes}") long maxBytes, JsonMapper jsonMapper) {
        if (maxBytes < 1) {
            throw new IllegalArgumentException("chagok.request.max-body-bytes는 1 이상이어야 한다");
        }
        this.maxBytes = maxBytes;
        this.errorResponder = new SecurityErrorResponder(jsonMapper);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
        throws ServletException, IOException {
        long length = request.getContentLengthLong();
        if (length > maxBytes) {
            log.debug("request body too large: {} bytes", length);
            errorResponder.respond(response, ErrorCode.INVALID_INPUT);
            return;
        }
        chain.doFilter(length < 0 ? new LimitedBodyRequest(request, maxBytes) : request, response);
    }

    /** 길이를 모르는 본문을 상한까지만 읽게 한다. */
    static final class LimitedBodyRequest extends HttpServletRequestWrapper {

        private final long maxBytes;
        private ServletInputStream limited;

        LimitedBodyRequest(HttpServletRequest request, long maxBytes) {
            super(request);
            this.maxBytes = maxBytes;
        }

        @Override
        public ServletInputStream getInputStream() throws IOException {
            if (limited == null) {
                limited = new LimitedInputStream(super.getInputStream(), maxBytes);
            }
            return limited;
        }

        /** {@code getReader}로 읽어도 같은 상한을 거친다. */
        @Override
        public BufferedReader getReader() throws IOException {
            String encoding = getCharacterEncoding();
            Charset charset = encoding == null ? StandardCharsets.UTF_8 : Charset.forName(encoding);
            return new BufferedReader(new InputStreamReader(getInputStream(), charset));
        }
    }

    static final class LimitedInputStream extends ServletInputStream {

        private final ServletInputStream delegate;
        private final long maxBytes;
        private long read;

        LimitedInputStream(ServletInputStream delegate, long maxBytes) {
            this.delegate = delegate;
            this.maxBytes = maxBytes;
        }

        @Override
        public int read() throws IOException {
            int b = delegate.read();
            if (b >= 0) {
                count(1);
            }
            return b;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            int n = delegate.read(buffer, offset, length);
            if (n > 0) {
                count(n);
            }
            return n;
        }

        private void count(int n) {
            read += n;
            if (read > maxBytes) {
                throw new RequestBodyTooLargeException();
            }
        }

        @Override
        public boolean isFinished() {
            return delegate.isFinished();
        }

        @Override
        public boolean isReady() {
            return delegate.isReady();
        }

        @Override
        public void setReadListener(ReadListener listener) {
            delegate.setReadListener(listener);
        }
    }
}
