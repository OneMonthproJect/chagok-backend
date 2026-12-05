package com.wanted.chagok.domain.shop.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.wanted.chagok.domain.shop.service.BusinessStatusClient.Kind;
import com.wanted.chagok.domain.shop.service.BusinessStatusClient.Result;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** API 60의 외부 호출 (chagok-docs#317 02-2 E): 상태 다섯 가지 해석, 이용 불가, 키 인코딩, 로그 비노출. */
@ExtendWith(OutputCaptureExtension.class)
class BusinessStatusClientTest {

    private static final String KEY = "Ab12+cd/ef==SERVICEKEY";
    private static final String BRN = "1234567890";

    private FakeHttpServer server;

    @BeforeEach
    void start() throws Exception {
        server = new FakeHttpServer();
    }

    @AfterEach
    void stop() {
        server.close();
    }

    private BusinessStatusClient client(String key) {
        return new BusinessStatusClient(server.baseUrl(), key, Duration.ofSeconds(1), Duration.ofMillis(400));
    }

    private static String item(String bNo, String sttCd, String taxType, String endDt) {
        return """
            {"request_cnt":1,"match_cnt":1,"status_code":"OK","data":[{"b_no":"%s","b_stt":"","b_stt_cd":"%s",
             "tax_type":"%s","tax_type_cd":"","end_dt":"%s","utcc_yn":"N","tax_type_change_dt":"","invoice_apply_dt":""}]}
            """.formatted(bNo, sttCd, taxType, endDt);
    }

    @Test
    @DisplayName("b_stt_cd 01·02·03 → ACTIVE·SUSPENDED·CLOSED(폐업일 end_dt)")
    void statusCodes() {
        server.respond(200, item(BRN, "01", "부가가치세 일반과세자", ""));
        assertThat(client(KEY).lookup(BRN)).isEqualTo(new Result(Kind.ACTIVE, null));

        server.respond(200, item(BRN, "02", "부가가치세 일반과세자", ""));
        assertThat(client(KEY).lookup(BRN)).isEqualTo(new Result(Kind.SUSPENDED, null));

        server.respond(200, item(BRN, "03", "부가가치세 일반과세자", "20250131"));
        assertThat(client(KEY).lookup(BRN)).isEqualTo(new Result(Kind.CLOSED, LocalDate.of(2025, 1, 31)));

        server.respond(200, item(BRN, "03", "부가가치세 일반과세자", ""));
        assertThat(client(KEY).lookup(BRN)).isEqualTo(new Result(Kind.CLOSED, null));
    }

    @Test
    @DisplayName("빈 코드 + 「등록되지 않은」 안내 → NOT_REGISTERED, 빈 코드인데 안내가 다르면 UNAVAILABLE")
    void notRegistered() {
        server.respond(200, item(BRN, "", "국세청에 등록되지 않은 사업자등록번호입니다.", ""));
        assertThat(client(KEY).lookup(BRN).kind()).isEqualTo(Kind.NOT_REGISTERED);

        server.respond(200, item(BRN, "", "", ""));
        assertThat(client(KEY).lookup(BRN).kind()).isEqualTo(Kind.UNAVAILABLE);
    }

    @Test
    @DisplayName("모르는 코드·다른 번호의 결과·status_code가 OK 아님·5xx·JSON 아님 → UNAVAILABLE")
    void unexpected() {
        server.respond(200, item(BRN, "09", "", ""));
        assertThat(client(KEY).lookup(BRN).kind()).isEqualTo(Kind.UNAVAILABLE);

        server.respond(200, item("9999999999", "01", "", ""));
        assertThat(client(KEY).lookup(BRN).kind()).isEqualTo(Kind.UNAVAILABLE);

        server.respond(200, "{\"status_code\":\"BAD_JSON_REQUEST\",\"data\":[]}");
        assertThat(client(KEY).lookup(BRN).kind()).isEqualTo(Kind.UNAVAILABLE);

        server.respond(401, "{\"code\":-4,\"msg\":\"등록되지 않은 인증키\"}");
        assertThat(client(KEY).lookup(BRN).kind()).isEqualTo(Kind.UNAVAILABLE);

        server.respond(200, "<OpenAPI_ServiceResponse>SERVICE ERROR</OpenAPI_ServiceResponse>").contentType("text/xml");
        assertThat(client(KEY).lookup(BRN).kind()).isEqualTo(Kind.UNAVAILABLE);
    }

    @Test
    @DisplayName("요청: POST, 본문 {\"b_no\":[번호]}, 키의 +·/·= 인코딩, returnType=JSON")
    void request() {
        server.respond(200, item(BRN, "01", "", ""));

        client(KEY).lookup(BRN);

        assertThat(server.method()).isEqualTo("POST");
        assertThat(server.requestBody()).isEqualTo("{\"b_no\":[\"1234567890\"]}");
        String raw = server.rawQuery();
        assertThat(raw).contains("returnType=JSON").doesNotContain("+");
        String sentKey = raw.substring(raw.indexOf("serviceKey=") + "serviceKey=".length(), raw.indexOf("&"));
        assertThat(URLDecoder.decode(sentKey, StandardCharsets.UTF_8)).isEqualTo(KEY);
    }

    @Test
    @DisplayName("키 없음 → 외부를 부르지 않고 UNAVAILABLE. 시간 초과 → UNAVAILABLE, 재시도 없음")
    void keyMissingAndTimeout() {
        assertThat(client("").lookup(BRN).kind()).isEqualTo(Kind.UNAVAILABLE);
        assertThat(server.calls()).isZero();

        server.respond(200, item(BRN, "01", "", "")).delay(1_500);
        assertThat(client(KEY).lookup(BRN).kind()).isEqualTo(Kind.UNAVAILABLE);
        assertThat(server.calls()).isEqualTo(1);
    }

    @Test
    @DisplayName("로그에 키·사업자등록번호·응답 원문이 남지 않는다")
    void logsWithoutSecrets(CapturedOutput output) {
        server.respond(200, item(BRN, "01", "고유과세유형문구", ""));
        client(KEY).lookup(BRN);
        server.respond(500, "{\"msg\":\"고유오류원문\"}");
        client(KEY).lookup(BRN);

        assertThat(output.getAll())
            .contains("public-data nts result=ACTIVE")
            .contains("public-data nts result=CALL_FAILED")
            .doesNotContain("SERVICEKEY")
            .doesNotContain(BRN)
            .doesNotContain("고유과세유형문구")
            .doesNotContain("고유오류원문")
            .doesNotContain(server.baseUrl());
    }
}
