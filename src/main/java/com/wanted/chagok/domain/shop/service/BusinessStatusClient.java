package com.wanted.chagok.domain.shop.service;

import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 국세청 사업자등록정보 상태조회 API 호출 (API 60, chagok-docs#317 02-2 E). 인증키는 서버 환경변수 {@code CHAGOK_NTS_SERVICE_KEY}
 * (공공데이터포털의 일반 인증키 「Decoding」 값)로만 받고 브라우저·응답·로그에 내보내지 않는다. 키가 없거나 호출·해석에 실패하면
 * {@link Kind#UNAVAILABLE}을 돌려주고 예외를 밖으로 내지 않는다(#277 안전장치 5·6·7). 자동 재시도는 하지 않는다.
 *
 * <p>로그에는 결과 종류와 걸린 시간만 남긴다. 키가 든 URL, 사업자등록번호, 예외 메시지, 응답 원문은 남기지 않는다.
 *
 * <p>외부 응답 모양({@code data[].b_stt_cd} 01 계속·02 휴업·03 폐업, 미등록 번호는 빈 코드 + 「등록되지 않은」 안내 문구,
 * {@code end_dt} yyyyMMdd)은 공개 명세 원문과 아직 대조하지 못했다(#317 02-2, 키 발급 때 확인). 그 밖의 모양은
 * {@code UNAVAILABLE}로 본다 — 확인하지 못한 것을 성공으로 보이지 않는다.
 */
@Component
public class BusinessStatusClient {

    private static final Logger log = LoggerFactory.getLogger(BusinessStatusClient.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final DateTimeFormatter END_DATE = DateTimeFormatter.BASIC_ISO_DATE;

    private final RestClient restClient;
    private final String serviceKey;

    public BusinessStatusClient(
        @Value("${chagok.public-data.nts.base-url}") String baseUrl,
        @Value("${chagok.public-data.nts.service-key:}") String serviceKey,
        @Value("${chagok.public-data.connect-timeout}") Duration connectTimeout,
        @Value("${chagok.public-data.read-timeout}") Duration readTimeout) {
        this.restClient = PublicDataHttp.restClient(baseUrl, connectTimeout, readTimeout);
        this.serviceKey = serviceKey == null ? "" : serviceKey.strip();
    }

    /** {@code brn}은 하이픈을 뺀 숫자 10자리(서비스가 정규화한 값). */
    public Result lookup(String brn) {
        if (serviceKey.isEmpty()) {
            log.info("public-data nts result=KEY_MISSING");
            return Result.unavailable();
        }
        long started = System.nanoTime();
        try {
            byte[] body = restClient.post()
                .uri("/api/nts-businessman/v1/status?serviceKey={key}&returnType=JSON", Map.of("key", serviceKey))
                .contentType(MediaType.APPLICATION_JSON)
                .body(JSON.writeValueAsString(Map.of("b_no", new String[] {brn})))
                .retrieve()
                .body(byte[].class);
            Result result = parse(body, brn);
            log.info("public-data nts result={} elapsedMs={}", result.kind(), elapsedMs(started));
            return result;
        } catch (RuntimeException e) {
            log.warn("public-data nts result=CALL_FAILED error={} elapsedMs={}", e.getClass().getSimpleName(), elapsedMs(started));
            return Result.unavailable();
        }
    }

    static Result parse(byte[] body, String brn) {
        if (body == null || body.length == 0) {
            return Result.unavailable();
        }
        JsonNode root = JSON.readTree(body);
        if (!"OK".equals(text(root.path("status_code")))) {
            return Result.unavailable();
        }
        for (JsonNode item : root.path("data")) {
            if (!brn.equals(text(item.path("b_no")))) {
                continue;
            }
            String code = text(item.path("b_stt_cd"));
            return switch (code) {
                case "01" -> new Result(Kind.ACTIVE, null);
                case "02" -> new Result(Kind.SUSPENDED, null);
                case "03" -> new Result(Kind.CLOSED, endDate(text(item.path("end_dt"))));
                case "" -> text(item.path("tax_type")).contains("등록되지 않은")
                    ? new Result(Kind.NOT_REGISTERED, null)
                    : Result.unavailable();
                default -> Result.unavailable();
            };
        }
        return Result.unavailable();
    }

    /** 폐업일이 비었거나 형식이 다르면 날짜 없이(null) 둔다. 폐업 판정 자체는 코드 03으로 이미 했다. */
    private static LocalDate endDate(String value) {
        if (value.length() != 8) {
            return null;
        }
        try {
            return LocalDate.parse(value, END_DATE);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String text(JsonNode node) {
        return node.isValueNode() && !node.isNull() ? node.asString() : "";
    }

    private static long elapsedMs(long started) {
        return Duration.ofNanos(System.nanoTime() - started).toMillis();
    }

    /** 외부 조회로 나올 수 있는 다섯 가지. 시연용 예외({@code DEMO_EXCEPTION})는 외부를 부르지 않으므로 서비스가 정한다. */
    public enum Kind { ACTIVE, SUSPENDED, CLOSED, NOT_REGISTERED, UNAVAILABLE }

    public record Result(Kind kind, LocalDate closedDate) {

        static Result unavailable() {
            return new Result(Kind.UNAVAILABLE, null);
        }
    }
}
