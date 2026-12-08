package com.wanted.chagok.domain.shop.service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 행정안전부 도로명주소 검색 API 호출 (API 59, chagok-docs#317 02-2 D). 인증키는 서버 환경변수 {@code CHAGOK_JUSO_API_KEY}로만 받고
 * 브라우저·응답·로그에 내보내지 않는다. 키가 없거나 호출·해석에 실패하면 {@link Result#unavailable()}을 돌려주고 예외를 밖으로 내지 않는다
 * (#277 안전장치 5·7). 자동 재시도는 하지 않는다.
 *
 * <p>로그에는 결과 종류와 걸린 시간만 남긴다. 요청 URL에 키·검색어가 들어 있으므로 URL·예외 메시지·응답 원문을 남기지 않는다.
 *
 * <p>외부 응답 모양({@code results.common.errorCode}·{@code results.juso[].roadAddr} 등)은 공개 명세 원문과 아직 대조하지 못했다
 * (#317 02-2, 키 발급 때 확인). 모르는 모양이면 해석 실패로 보고 {@code UNAVAILABLE}로 돌린다 — 확인하지 못한 것을 성공으로 보이지 않는다.
 */
@Component
class AddressSearchClient {

    private static final Logger log = LoggerFactory.getLogger(AddressSearchClient.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** 검색어를 바꾸면 되는 오류 코드(검색어 형식·길이·특수문자·검색 범위). 그 밖의 코드(키·시스템)는 이용 불가로 본다. */
    private static final Set<String> KEYWORD_ERRORS = Set.of(
        "E0005", "E0006", "E0008", "E0009", "E0010", "E0011", "E0012", "E0013", "E0015");

    private final RestClient restClient;
    private final String apiKey;

    public AddressSearchClient(
        @Value("${chagok.public-data.juso.base-url}") String baseUrl,
        @Value("${chagok.public-data.juso.api-key:}") String apiKey,
        @Value("${chagok.public-data.connect-timeout}") Duration connectTimeout,
        @Value("${chagok.public-data.read-timeout}") Duration readTimeout) {
        this.restClient = PublicDataHttp.restClient(baseUrl, connectTimeout, readTimeout);
        this.apiKey = apiKey == null ? "" : apiKey.strip();
    }

    /**
     * {@code page}는 0부터(08 관례). 외부 API에는 1부터로 바꿔 보낸다. 59·73은 쪽 번호에 상한이 없으므로(08) {@code page + 1}이
     * int를 넘어 음수가 되지 않게 {@link Integer#MAX_VALUE}에서 멈춘다 — 그런 쪽은 어차피 건수 밖이라 빈 목록이다 (chagok-backend#312 SEC-B3-1).
     */
    public Result search(String keyword, int page, int size) {
        if (apiKey.isEmpty()) {
            log.info("public-data juso result=KEY_MISSING");
            return Result.unavailable();
        }
        long started = System.nanoTime();
        try {
            byte[] body = PublicDataHttp.readBody(restClient.get()
                .uri("/addrlink/addrLinkApi.do?confmKey={key}&currentPage={page}&countPerPage={size}&keyword={keyword}&resultType=json",
                    Map.of("key", apiKey, "page", currentPage(page), "size", size, "keyword", keyword)));
            Result result = parse(body, page, size);
            log.info("public-data juso result={} elapsedMs={}", result.kind(), elapsedMs(started));
            return result;
        } catch (RuntimeException e) {
            log.warn("public-data juso result=CALL_FAILED error={} elapsedMs={}", e.getClass().getSimpleName(), elapsedMs(started));
            return Result.unavailable();
        }
    }

    /**
     * 정상 모양만 OK로 본다: errorCode "0", 숫자 totalCount, {@code juso}가 배열(0건이면 null도 허용), 모든 줄에 도로명주소, 건수가 있는
     * 쪽 안인데 줄이 0개가 아님. 그 밖은 UNAVAILABLE — 해석하지 못한 응답이 「0건」이나 빈 주소 줄로 보이지 않게 한다(#277 안전장치 7).
     */
    static Result parse(byte[] body, int page, int size) {
        if (body == null || body.length == 0) {
            return Result.unavailable();
        }
        // 응답이 JSON이 아니거나 숫자 칸이 비어 있으면 Jackson·숫자 변환 예외가 나고, search()가 UNAVAILABLE로 돌린다
        JsonNode results = JSON.readTree(body).path("results");
        JsonNode common = results.path("common");
        String errorCode = text(common.path("errorCode"));
        if (KEYWORD_ERRORS.contains(errorCode)) {
            return Result.invalidKeyword();
        }
        if (!"0".equals(errorCode)) {
            return Result.unavailable();
        }
        long total = Long.parseLong(text(common.path("totalCount")).strip());
        JsonNode list = results.path("juso");
        boolean noList = list.isNull() || list.isMissingNode();
        if (total < 0 || !(list.isArray() || (noList && total == 0))) {
            return Result.unavailable();
        }
        List<Address> items = new ArrayList<>();
        for (JsonNode juso : list) {
            String road = text(juso.path("roadAddr")).strip();
            if (road.isEmpty()) {
                return Result.unavailable();
            }
            items.add(new Address(road, text(juso.path("jibunAddr")).strip(), text(juso.path("zipNo")).strip()));
        }
        if (items.isEmpty() && (long) page * size < total) {
            return Result.unavailable();
        }
        return new Result(Kind.OK, items, total);
    }

    /** 0부터 쪽 번호 → 외부 1부터 currentPage. {@code long}으로 더해 넘침 없이 {@link Integer#MAX_VALUE}에서 자른다. */
    static int currentPage(int page) {
        return (int) Math.min((long) page + 1, Integer.MAX_VALUE);
    }

    /** 문자열·숫자 값만 글자로 읽는다. null·객체·배열·없음은 빈 글자("null" 글자가 주소로 들어가지 않게). */
    private static String text(JsonNode node) {
        return node.isValueNode() && !node.isNull() ? node.asString() : "";
    }

    private static long elapsedMs(long started) {
        return Duration.ofNanos(System.nanoTime() - started).toMillis();
    }

    public enum Kind { OK, INVALID_KEYWORD, UNAVAILABLE }

    public record Address(String roadAddress, String jibunAddress, String zipCode) {
    }

    public record Result(Kind kind, List<Address> items, long totalCount) {

        static Result unavailable() {
            return new Result(Kind.UNAVAILABLE, List.of(), 0);
        }

        static Result invalidKeyword() {
            return new Result(Kind.INVALID_KEYWORD, List.of(), 0);
        }
    }
}
