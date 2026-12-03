package com.wanted.chagok.global;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * 길이를 모르는 본문(chunked)의 상한을 <b>실제 Tomcat</b>과 MVC 메시지 변환기(Jackson)로 본다 (08 0.1, D-97, chagok-backend#201 PM 사후 리뷰 minor 2).
 * {@code RequestBodyLimitFilterTest}는 필터만, {@code SecurityHeadersTest}는 MockMvc라 {@code Content-Length}가 늘 붙는다.
 * {@link HttpRequest.BodyPublishers#ofInputStream}은 길이를 모르므로 HTTP/1.1 chunked로 보낸다. 앱 전체가 뜨므로 MySQL이 필요하다({@code ./gradlew dbTest}).
 */
@Tag("db")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RequestBodyLimitDbTest {

    @LocalServerPort
    private int port;

    private final HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    private HttpResponse<String> postChunked(byte[] body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/auth/login"))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body)))
            .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    @DisplayName("chunked 본문이 1MB를 넘으면 Jackson이 읽는 중에 끊겨 400 INVALID_INPUT(fieldErrors 빈 배열) JSON, 보안 헤더 포함")
    void chunkedOverLimitIsBadRequest() throws Exception {
        byte[] json = "{\"loginId\":\"t_chunk_nobody\",\"password\":\"x\"}".getBytes(StandardCharsets.UTF_8);
        byte[] body = new byte[1_048_577 + json.length];
        Arrays.fill(body, 0, 1_048_577, (byte) ' ');
        System.arraycopy(json, 0, body, 1_048_577, json.length);

        HttpResponse<String> res = postChunked(body);

        assertThat(res.statusCode()).isEqualTo(400);
        assertThat(res.headers().firstValue("Content-Type").orElse("")).contains("application/json");
        assertThat(res.body()).contains("\"INVALID_INPUT\"").contains("\"fieldErrors\":[]").doesNotContain("Exception");
        assertThat(res.headers().firstValue("X-Content-Type-Options")).contains("nosniff");
    }

    @Test
    @DisplayName("상한 안의 chunked 본문은 그대로 읽혀 로그인까지 간다(없는 아이디 → 401 LOGIN_FAILED)")
    void chunkedWithinLimitIsRead() throws Exception {
        HttpResponse<String> res = postChunked("{\"loginId\":\"t_chunk_nobody\",\"password\":\"x\"}".getBytes(StandardCharsets.UTF_8));

        assertThat(res.statusCode()).isEqualTo(401);
        assertThat(res.body()).contains("\"LOGIN_FAILED\"");
    }
}
