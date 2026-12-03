package com.wanted.chagok.domain.shop.service;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.time.Duration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.DefaultUriBuilderFactory;

/**
 * 공공데이터 클라이언트 두 개(API 59 주소 검색, 60 사업자 상태조회)가 같은 방식으로 {@link RestClient}를 만들고 응답을 읽는다: 연결·응답 시간 제한,
 * 템플릿 변수 값의 엄격한 인코딩, 리다이렉트 따라가지 않음, 응답 크기 상한. 이 패키지 밖에서는 쓰지 않는다(chagok-docs#317 02-2 「0. 공통」).
 */
final class PublicDataHttp {

    /** 응답 본문 상한 (PM 리뷰 chagok-backend#211 1). 정상 응답은 수 KB라 넘으면 해석하지 않고 실패로 본다 */
    static final int MAX_RESPONSE_BYTES = 1024 * 1024;

    private PublicDataHttp() {
    }

    static RestClient restClient(String baseUrl, Duration connectTimeout, Duration readTimeout) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory() {
            @Override
            protected void prepareConnection(HttpURLConnection connection, String httpMethod) throws IOException {
                super.prepareConnection(connection, httpMethod);
                // 3xx를 따라가지 않는다: 키가 든 URL이 다른 호스트로 넘어가지 않게(PM 리뷰 #211 2). 3xx는 readBody에서 실패 → UNAVAILABLE
                connection.setInstanceFollowRedirects(false);
            }
        };
        factory.setConnectTimeout(connectTimeout);
        // LIMIT: 응답 시간 제한은 「읽기 한 번」 기준이라, 조금씩 보내는 서버면 전체가 3초를 넘을 수 있다. 서비스 관리자 전용·호출이 적어
        // 그대로 둔다. 전체 마감이 필요해지면 요청마다 마감 시각을 거는 클라이언트로 바꾼다 (chagok-docs#317 02-2 「0. 공통」)
        factory.setReadTimeout(readTimeout);
        // 키·검색어 같은 변수 값의 '&'·'+'·'='·'/'까지 인코딩해 쿼리 구분자로 읽히지 않게 한다
        DefaultUriBuilderFactory uriFactory = new DefaultUriBuilderFactory(baseUrl);
        uriFactory.setEncodingMode(DefaultUriBuilderFactory.EncodingMode.TEMPLATE_AND_VALUES);
        return RestClient.builder()
            .requestFactory(factory)
            .uriBuilderFactory(uriFactory)
            .build();
    }

    /**
     * 요청을 보내고 본문을 최대 {@link #MAX_RESPONSE_BYTES}까지 읽는다. 2xx가 아니면(4xx·5xx·3xx) {@link UpstreamStatusException}, 상한을 넘으면
     * {@link ResponseTooLargeException}, 입출력 오류는 RestClient가 감싼 예외 — 모두 호출 쪽에서 {@code UNAVAILABLE}이 된다.
     * 예외 메시지에는 외부 응답 내용을 넣지 않는다(로그는 예외 클래스 이름만).
     */
    static byte[] readBody(RestClient.RequestHeadersSpec<?> request) {
        return request.exchange((req, response) -> {
            // 2xx가 아니면 본문을 읽지 않는다: 4xx·5xx와 따라가지 않은 3xx(본문이 정상 모양이어도 성공으로 보이지 않게, #277 안전장치 7)
            if (!response.getStatusCode().is2xxSuccessful()) {
                throw new UpstreamStatusException();
            }
            try (InputStream in = response.getBody()) {
                byte[] bytes = in.readNBytes(MAX_RESPONSE_BYTES + 1);
                if (bytes.length > MAX_RESPONSE_BYTES) {
                    throw new ResponseTooLargeException();
                }
                return bytes;
            }
        });
    }

    /** 외부 API가 2xx가 아닌 상태로 답함 */
    static final class UpstreamStatusException extends RuntimeException {
        UpstreamStatusException() {
            super("upstream non-2xx status");
        }
    }

    /** 외부 응답이 상한보다 큼 */
    static final class ResponseTooLargeException extends RuntimeException {
        ResponseTooLargeException() {
            super("upstream response too large");
        }
    }
}
