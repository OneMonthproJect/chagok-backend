package com.wanted.chagok.global.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.global.error.GlobalExceptionHandler;
import com.wanted.chagok.global.error.RequestBodyTooLargeException;
import com.wanted.chagok.global.response.ApiResponse;
import jakarta.servlet.ServletRequest;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

/**
 * 길이를 모르는 본문(chunked)의 상한 (08 0.1, D-97). 길이를 아는 본문은 {@code SecurityHeadersTest}가 실제 필터 체인으로 본다.
 */
class RequestBodyLimitFilterTest {

    /** Content-Length 없이 오는 요청. */
    private static MockHttpServletRequest chunked(byte[] body) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/vehicles/1/visits") {
            @Override
            public long getContentLengthLong() {
                return -1;
            }
        };
        request.setContent(body);
        return request;
    }

    private static byte[] readAll(ServletRequest request) throws IOException {
        try (InputStream in = request.getInputStream()) {
            return in.readAllBytes();
        }
    }

    @Test
    @DisplayName("길이를 모르는 본문은 상한까지는 그대로 읽힌다")
    void chunkedWithinLimit() throws Exception {
        RequestBodyLimitFilter filter = new RequestBodyLimitFilter(10, JsonMapper.builder().build());
        AtomicReference<byte[]> read = new AtomicReference<>();

        filter.doFilter(chunked(new byte[10]), new MockHttpServletResponse(), (req, res) -> read.set(readAll(req)));

        assertThat(read.get()).hasSize(10);
    }

    @Test
    @DisplayName("길이를 모르는 본문이 상한을 넘는 순간 RequestBodyTooLargeException → 전역 처리기가 400 INVALID_INPUT(fieldErrors 빈 배열)")
    void chunkedOverLimit() {
        RequestBodyLimitFilter filter = new RequestBodyLimitFilter(10, JsonMapper.builder().build());

        assertThatThrownBy(() -> filter.doFilter(chunked(new byte[11]), new MockHttpServletResponse(), (req, res) -> readAll(req)))
            .isInstanceOf(RequestBodyTooLargeException.class);

        ResponseEntity<ApiResponse<Void>> response = new GlobalExceptionHandler().handleBodyTooLarge(new RequestBodyTooLargeException());
        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getBody().error().code()).isEqualTo(ErrorCode.INVALID_INPUT.name());
        assertThat(response.getBody().error().fieldErrors()).isEmpty();
    }

    @Test
    @DisplayName("getReader로 읽어도 같은 상한을 거친다")
    void chunkedReaderOverLimit() {
        RequestBodyLimitFilter filter = new RequestBodyLimitFilter(10, JsonMapper.builder().build());

        assertThatThrownBy(() -> filter.doFilter(chunked(new byte[11]), new MockHttpServletResponse(), (req, res) -> {
            java.io.BufferedReader reader = req.getReader();
            while (reader.read() >= 0) {
                // 끝까지 읽는다
            }
        })).isInstanceOf(RequestBodyTooLargeException.class);
    }

    @Test
    @DisplayName("Content-Length가 상한을 넘으면 다음 필터를 부르지 않고 400 JSON")
    void knownLengthOverLimit() throws Exception {
        RequestBodyLimitFilter filter = new RequestBodyLimitFilter(10, JsonMapper.builder().build());
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/auth/login");
        request.setContent(new byte[11]);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<Boolean> called = new AtomicReference<>(false);

        filter.doFilter(request, response, (req, res) -> called.set(true));

        assertThat(called.get()).isFalse();
        assertThat(response.getStatus()).isEqualTo(400);
        assertThat(response.getContentAsString()).contains("\"code\":\"INVALID_INPUT\"").contains("\"fieldErrors\":[]");
    }

    @Test
    @DisplayName("상한이 1보다 작으면 서버가 뜨지 않는다")
    void rejectsInvalidLimit() {
        assertThatThrownBy(() -> new RequestBodyLimitFilter(0, JsonMapper.builder().build()))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
