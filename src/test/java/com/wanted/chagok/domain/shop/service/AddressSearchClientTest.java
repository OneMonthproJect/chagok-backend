package com.wanted.chagok.domain.shop.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.wanted.chagok.domain.shop.service.AddressSearchClient.Kind;
import com.wanted.chagok.domain.shop.service.AddressSearchClient.Result;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** API 59의 외부 호출 (chagok-docs#317 02-2 D): 로컬 가짜 서버로 정상·검색어 오류·이용 불가·시간 초과·인코딩·로그 비노출. */
@ExtendWith(OutputCaptureExtension.class)
class AddressSearchClientTest {

    private static final String KEY = "devU01TX0FVVEgy+/=KEY";

    private FakeHttpServer server;

    @BeforeEach
    void start() throws Exception {
        server = new FakeHttpServer();
    }

    @AfterEach
    void stop() {
        server.close();
    }

    private AddressSearchClient client(String key) {
        return new AddressSearchClient(server.baseUrl(), key, Duration.ofSeconds(1), Duration.ofMillis(400));
    }

    private static Map<String, String> query(String raw) {
        return Arrays.stream(raw.split("&"))
            .map(p -> p.split("=", 2))
            .collect(Collectors.toMap(p -> p[0], p -> URLDecoder.decode(p[1], StandardCharsets.UTF_8)));
    }

    @Test
    @DisplayName("정상: results.juso[]를 도로명·지번·우편번호로, totalCount를 건수로. page 0 → currentPage 1")
    void ok() {
        server.respond(200, """
            {"results":{"common":{"errorMessage":"정상","countPerPage":"10","totalCount":"12","errorCode":"0","currentPage":"2"},
              "juso":[{"roadAddr":"서울특별시 중구 세종대로 110","jibunAddr":"서울특별시 중구 태평로1가 31","zipNo":"04524","bdNm":"서울특별시청"}]}}
            """);

        Result result = client(KEY).search("세종대로 110", 1, 10);

        assertThat(result.kind()).isEqualTo(Kind.OK);
        assertThat(result.totalCount()).isEqualTo(12);
        assertThat(result.items()).containsExactly(
            new AddressSearchClient.Address("서울특별시 중구 세종대로 110", "서울특별시 중구 태평로1가 31", "04524"));
        Map<String, String> q = query(server.rawQuery());
        assertThat(q).containsEntry("currentPage", "2").containsEntry("countPerPage", "10").containsEntry("resultType", "json");
        assertThat(server.method()).isEqualTo("GET");
    }

    @ParameterizedTest(name = "page {0} → currentPage {1}")
    @CsvSource({"0, 1", "1, 2", "2147483646, 2147483647", "2147483647, 2147483647"})
    @DisplayName("쪽 번호가 커도 외부 currentPage는 int 넘침으로 음수가 되지 않는다 — Integer.MAX_VALUE에서 멈춤 (59·73, chagok-backend#312 SEC-B3-1)")
    void currentPageNeverOverflows(int page, long expected) {
        server.respond(200, "{\"results\":{\"common\":{\"errorCode\":\"0\",\"totalCount\":\"0\"},\"juso\":[]}}");

        Result result = client(KEY).search("세종대로", page, 10);

        long sent = Long.parseLong(query(server.rawQuery()).get("currentPage"));
        assertThat(sent).isPositive().isEqualTo(expected);
        assertThat(result.kind()).isEqualTo(Kind.OK);
    }

    @Test
    @DisplayName("인코딩: 키의 +·/·=와 검색어의 &·한글·공백이 값 그대로 전달된다(쿼리 구분자로 읽히지 않음)")
    void encodesValues() {
        server.respond(200, "{\"results\":{\"common\":{\"errorCode\":\"0\",\"totalCount\":\"0\"},\"juso\":[]}}");

        client(KEY).search("세종대로&page=9 110", 0, 10);

        String raw = server.rawQuery();
        assertThat(raw).doesNotContain("+").doesNotContain("page=9");
        Map<String, String> q = query(raw);
        assertThat(q).containsEntry("confmKey", KEY).containsEntry("keyword", "세종대로&page=9 110").containsEntry("currentPage", "1");
    }

    @Test
    @DisplayName("0건은 OK + 빈 목록(이용 불가가 아님)")
    void noResult() {
        server.respond(200, "{\"results\":{\"common\":{\"errorCode\":\"0\",\"totalCount\":\"0\"},\"juso\":null}}");

        Result result = client(KEY).search("없는주소", 0, 10);

        assertThat(result.kind()).isEqualTo(Kind.OK);
        assertThat(result.items()).isEmpty();
        assertThat(result.totalCount()).isZero();
    }

    @Test
    @DisplayName("검색어 오류 코드(E0008 등) → INVALID_KEYWORD, 키·시스템 오류(E0001·-999) → UNAVAILABLE")
    void errorCodes() {
        server.respond(200, "{\"results\":{\"common\":{\"errorCode\":\"E0008\",\"errorMessage\":\"검색어는 두글자 이상\",\"totalCount\":\"0\"},\"juso\":null}}");
        assertThat(client(KEY).search("가나", 0, 10).kind()).isEqualTo(Kind.INVALID_KEYWORD);

        server.respond(200, "{\"results\":{\"common\":{\"errorCode\":\"E0001\",\"errorMessage\":\"승인되지 않은 KEY\",\"totalCount\":\"0\"},\"juso\":null}}");
        assertThat(client(KEY).search("세종대로", 0, 10).kind()).isEqualTo(Kind.UNAVAILABLE);

        server.respond(200, "{\"results\":{\"common\":{\"errorCode\":\"-999\",\"totalCount\":\"0\"}}}");
        assertThat(client(KEY).search("세종대로", 0, 10).kind()).isEqualTo(Kind.UNAVAILABLE);
    }

    @Test
    @DisplayName("키 없음 → 외부를 부르지 않고 UNAVAILABLE")
    void keyMissing() {
        assertThat(client("").search("세종대로", 0, 10).kind()).isEqualTo(Kind.UNAVAILABLE);
        assertThat(client("  ").search("세종대로", 0, 10).kind()).isEqualTo(Kind.UNAVAILABLE);
        assertThat(server.calls()).isZero();
    }

    @Test
    @DisplayName("HTTP 5xx·JSON 아님·모르는 모양·빈 본문 → UNAVAILABLE (성공으로 보이지 않음)")
    void unexpectedResponses() {
        server.respond(500, "{\"error\":\"down\"}");
        assertThat(client(KEY).search("세종대로", 0, 10).kind()).isEqualTo(Kind.UNAVAILABLE);

        server.respond(200, "<html>점검 중</html>").contentType("text/html");
        assertThat(client(KEY).search("세종대로", 0, 10).kind()).isEqualTo(Kind.UNAVAILABLE);

        server.respond(200, "{\"something\":\"else\"}").contentType("application/json");
        assertThat(client(KEY).search("세종대로", 0, 10).kind()).isEqualTo(Kind.UNAVAILABLE);

        server.respond(200, "{\"results\":{\"common\":{\"errorCode\":\"0\",\"totalCount\":\"\"}}}");
        assertThat(client(KEY).search("세종대로", 0, 10).kind()).isEqualTo(Kind.UNAVAILABLE);

        server.respond(200, "");
        assertThat(client(KEY).search("세종대로", 0, 10).kind()).isEqualTo(Kind.UNAVAILABLE);
    }

    @Test
    @DisplayName("모양이 어긋난 정상 코드 응답 → UNAVAILABLE: 건수 있는데 목록 없음·목록이 객체·도로명주소 빈 줄·null 주소·건수 안 쪽인데 0줄")
    void malformedOkResponses() {
        server.respond(200, "{\"results\":{\"common\":{\"errorCode\":\"0\",\"totalCount\":\"3\"},\"juso\":null}}");
        assertThat(client(KEY).search("세종대로", 0, 10).kind()).isEqualTo(Kind.UNAVAILABLE);

        server.respond(200, "{\"results\":{\"common\":{\"errorCode\":\"0\",\"totalCount\":\"1\"},\"juso\":{\"roadAddr\":\"세종대로 1\"}}}");
        assertThat(client(KEY).search("세종대로", 0, 10).kind()).isEqualTo(Kind.UNAVAILABLE);

        server.respond(200, "{\"results\":{\"common\":{\"errorCode\":\"0\",\"totalCount\":\"2\"},\"juso\":[{\"roadAddr\":\"세종대로 1\",\"zipNo\":\"04524\"},{\"jibunAddr\":\"태평로1가\",\"zipNo\":\"04524\"}]}}");
        assertThat(client(KEY).search("세종대로", 0, 10).kind()).isEqualTo(Kind.UNAVAILABLE);

        server.respond(200, "{\"results\":{\"common\":{\"errorCode\":\"0\",\"totalCount\":\"1\"},\"juso\":[{\"roadAddr\":null,\"zipNo\":\"04524\"}]}}");
        assertThat(client(KEY).search("세종대로", 0, 10).kind()).isEqualTo(Kind.UNAVAILABLE);

        server.respond(200, "{\"results\":{\"common\":{\"errorCode\":\"0\",\"totalCount\":\"12\"},\"juso\":[]}}");
        assertThat(client(KEY).search("세종대로", 1, 10).kind()).isEqualTo(Kind.UNAVAILABLE);
    }

    @Test
    @DisplayName("건수보다 뒤쪽을 부르면 빈 목록 OK(쪽 밖), null 지번·우편번호는 빈 글자로")
    void pageBeyondAndNullOptionalFields() {
        server.respond(200, "{\"results\":{\"common\":{\"errorCode\":\"0\",\"totalCount\":\"12\"},\"juso\":[]}}");
        assertThat(client(KEY).search("세종대로", 2, 10)).isEqualTo(new Result(Kind.OK, java.util.List.of(), 12));

        server.respond(200, "{\"results\":{\"common\":{\"errorCode\":\"0\",\"totalCount\":\"1\"},\"juso\":[{\"roadAddr\":\" 세종대로 1 \",\"jibunAddr\":null,\"zipNo\":null}]}}");
        assertThat(client(KEY).search("세종대로", 0, 10).items()).containsExactly(new AddressSearchClient.Address("세종대로 1", "", ""));
    }

    @Test
    @DisplayName("응답 시간 초과 → UNAVAILABLE, 자동 재시도 없음(호출 1번)")
    void timeout() {
        server.respond(200, "{\"results\":{\"common\":{\"errorCode\":\"0\",\"totalCount\":\"0\"},\"juso\":[]}}").delay(1_500);

        assertThat(client(KEY).search("세종대로", 0, 10).kind()).isEqualTo(Kind.UNAVAILABLE);
        assertThat(server.calls()).isEqualTo(1);
    }

    @Test
    @DisplayName("3xx 리다이렉트는 따라가지 않는다(키가 든 URL이 다른 곳으로 가지 않음) → 한 번만 부르고 UNAVAILABLE (PM 리뷰 #211 2)")
    void redirectNotFollowed() {
        server.respond(302, "").header("Location", server.baseUrl() + "/elsewhere");

        assertThat(client(KEY).search("세종대로", 0, 10).kind()).isEqualTo(Kind.UNAVAILABLE);
        assertThat(server.calls()).isEqualTo(1);

        // 따라가지 않은 3xx에 정상 모양 본문이 붙어 와도 성공으로 보이지 않는다(#277 안전장치 7)
        server.respond(302, "{\"results\":{\"common\":{\"errorCode\":\"0\",\"totalCount\":\"0\"},\"juso\":[]}}");
        assertThat(client(KEY).search("세종대로", 0, 10).kind()).isEqualTo(Kind.UNAVAILABLE);
        assertThat(server.calls()).isEqualTo(2);
    }

    @Test
    @DisplayName("응답이 1MB를 넘으면 해석하지 않고 UNAVAILABLE — 정상 모양이어도 (PM 리뷰 #211 1)")
    void responseSizeLimit() {
        String ok = "{\"results\":{\"common\":{\"errorCode\":\"0\",\"totalCount\":\"0\"},\"juso\":[]}}";
        server.respondBytes(200, (ok + " ".repeat(PublicDataHttp.MAX_RESPONSE_BYTES)).getBytes(StandardCharsets.UTF_8));
        assertThat(client(KEY).search("세종대로", 0, 10).kind()).isEqualTo(Kind.UNAVAILABLE);

        server.respond(200, ok + " ".repeat(1024)); // 상한 안의 공백은 그대로 정상
        assertThat(client(KEY).search("세종대로", 0, 10).kind()).isEqualTo(Kind.OK);
    }

    @Test
    @DisplayName("로그에 키·검색어·응답 원문이 남지 않는다 (실패해도)")
    void logsWithoutSecrets(CapturedOutput output) {
        server.respond(200, "{\"results\":{\"common\":{\"errorCode\":\"0\",\"totalCount\":\"1\"},\"juso\":[{\"roadAddr\":\"비밀로112\",\"jibunAddr\":\"\",\"zipNo\":\"00000\"}]}}");
        client(KEY).search("고유검색어123", 0, 10);
        server.respond(500, "{\"error\":\"고유응답원문\"}");
        client(KEY).search("고유검색어456", 0, 10);
        server.delay(1_500);
        client(KEY).search("고유검색어789", 0, 10);

        assertThat(output.getAll())
            .contains("public-data juso result=OK")
            .contains("public-data juso result=CALL_FAILED")
            .doesNotContain("devU01TX0FVVEgy")
            .doesNotContain("고유검색어")
            .doesNotContain("%EA%B3%A0%EC%9C%A0")
            .doesNotContain("비밀로112")
            .doesNotContain("고유응답원문")
            .doesNotContain(server.baseUrl());
    }
}
