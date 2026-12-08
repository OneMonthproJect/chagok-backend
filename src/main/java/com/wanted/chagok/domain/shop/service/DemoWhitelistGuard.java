package com.wanted.chagok.domain.shop.service;

import java.util.Arrays;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * {@code prod} 프로필에서 시연용 예외 번호(60 사업자 상태조회 {@code DEMO_EXCEPTION})가 살아 있으면 기동하지 않는다
 * (PM 리뷰 chagok-backend#211 3, #277 안전장치 8). {@code prod,demo}를 함께 켜면 {@code application-demo.yaml}의 번호가
 * 운영에 들어가 가짜 번호가 외부 조회 없이 「시연용 예외」가 되기 때문이다. 번호가 비어 있으면 아무것도 하지 않는다.
 */
@Component
class DemoWhitelistGuard {

    DemoWhitelistGuard(Environment environment,
        @Value("${chagok.public-data.nts.demo-whitelist:}") List<String> demoWhitelist) {
        boolean prod = Arrays.asList(environment.getActiveProfiles()).contains("prod");
        boolean hasNumbers = demoWhitelist.stream().anyMatch(number -> !number.isBlank());
        if (prod && hasNumbers) {
            throw new IllegalStateException(
                "chagok.public-data.nts.demo-whitelist must be empty with the prod profile (do not activate prod and demo together)");
        }
    }
}
