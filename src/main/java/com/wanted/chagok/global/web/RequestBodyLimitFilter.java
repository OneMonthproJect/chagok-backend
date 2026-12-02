package com.wanted.chagok.global.web;

import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.global.error.RequestBodyTooLargeException;
import com.wanted.chagok.global.response.ApiResponse;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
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
 * <p>요청 ID 필터 다음, 보안 필터보다 먼저 돈다. 그래서 토큰 없는 큰 요청도 401이 아니라 400이다(본문을 읽기 전에 끊는 것이 목적).
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class RequestBodyLimitFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RequestBodyLimitFilter.class);

    private final long maxBytes;
    private final JsonMapper jsonMapper;

    public RequestBodyLimitFilter(@Value("${chagok.request.max-body-bytes}") long maxBytes, JsonMapper jsonMapper) {
        if (maxBytes < 1) {
            throw new IllegalArgumentException("chagok.request.max-body-bytes는 1 이상이어야 한다");
        }
        this.maxBytes = maxBytes;
        this.jsonMapper = jsonMapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
        throws ServletException, IOException {
        long length = request.getContentLengthLong();
        if (length > maxBytes) {
            log.debug("request body too large: {} bytes", length);
            ErrorCode code = ErrorCode.INVALID_INPUT;
            response.setStatus(code.status().value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding("UTF-8");
            jsonMapper.writeValue(response.getOutputStream(), ApiResponse.fail(code));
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
