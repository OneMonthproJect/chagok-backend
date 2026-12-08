package com.wanted.chagok.global;

import static org.assertj.core.api.Assertions.assertThat;

import com.wanted.chagok.global.auth.TestAccountFixture;
import com.wanted.chagok.global.auth.TestJwts;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * UTF-8로 해석할 수 없는 쿼리 바이트를 <b>실제 Tomcat</b>으로 보낸다 (2차 통합 안정화 D10, 08 0.3). MockMvc는 Tomcat의 파라미터 디코딩을
 * 거치지 않아 {@code GlobalExceptionHandlerTest}만으로는 실제 경로를 지키지 못한다. 수정 전에는 Tomcat {@code InvalidParameterException}이
 * 예상 못 한 예외로 500이 났다. 롤백되지 않으므로 계정 픽스처는 끝에 지운다. 앱 전체가 뜨므로 MySQL이 필요하다({@code ./gradlew dbTest}).
 */
@Tag("db")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class InvalidQueryEncodingDbTest {

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    @Value("${chagok.jwt.secret}")
    private String secret;

    private final HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    private TestAccountFixture fixture;

    @BeforeEach
    void accounts() {
        fixture = TestAccountFixture.create(jdbc);
    }

    @AfterEach
    void cleanUp() {
        fixture.delete(jdbc);
    }

    private HttpResponse<String> get(String pathAndQuery) throws Exception {
        String token = "Bearer " + TestJwts.sign(secret,
            TestJwts.staff(fixture.ownerId(), fixture.shopId(), "OWNER", Instant.now().plusSeconds(3_600)));
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + pathAndQuery))
            .header("Authorization", token).GET().build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    @DisplayName("D10: 쿼리에 UTF-8이 아닌 바이트(CP949 「가」 = %B0%A1, %FF) → 500이 아니라 400 INVALID_INPUT, 디코딩 오류 문구 없음 / 정상 UTF-8 한글은 200")
    void undecodableQueryIsBadRequest() throws Exception {
        for (String query : new String[] {"/api/customers?q=%B0%A1", "/api/customers?q=%FF"}) {
            HttpResponse<String> res = get(query);
            assertThat(res.statusCode()).as(query).isEqualTo(400);
            assertThat(res.body()).contains("\"INVALID_INPUT\"").contains("\"fieldErrors\":[]")
                .doesNotContain("Character decoding").doesNotContain("Exception");
        }
        assertThat(get("/api/customers?q=%EA%B0%80").statusCode()).isEqualTo(200);   // UTF-8 「가」
    }
}
