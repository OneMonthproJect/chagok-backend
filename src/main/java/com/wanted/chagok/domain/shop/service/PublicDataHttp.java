package com.wanted.chagok.domain.shop.service;

import java.time.Duration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.DefaultUriBuilderFactory;

/**
 * 공공데이터 클라이언트 두 개(API 59 주소 검색, 60 사업자 상태조회)가 같은 방식으로 {@link RestClient}를 만든다: 연결·응답 시간 제한,
 * 템플릿 변수 값의 엄격한 인코딩. 이 패키지 밖에서는 쓰지 않는다(chagok-docs#317 02-2 「0. 공통」).
 */
final class PublicDataHttp {

    private PublicDataHttp() {
    }

    static RestClient restClient(String baseUrl, Duration connectTimeout, Duration readTimeout) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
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
}
