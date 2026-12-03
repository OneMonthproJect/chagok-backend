package com.wanted.chagok.domain.shop;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;

/**
 * #277 안전장치 8 (chagok-docs#317 02-2 E): 사업자 상태조회의 시연용 예외 번호는 {@code demo} 프로필에서만 값이 있다.
 * 실제 설정 파일(application.yaml·application-prod.yaml·application-demo.yaml)을 프로필별로 읽어 확인한다. 빈 설정 클래스만 띄우므로
 * DB가 필요 없다.
 */
class DemoWhitelistProfileTest {

    private static final String KEY = "chagok.public-data.nts.demo-whitelist";

    @Configuration(proxyBeanMethods = false)
    static class Empty {
    }

    private static String whitelist(String... profiles) {
        SpringApplication app = new SpringApplication(Empty.class);
        app.setWebApplicationType(WebApplicationType.NONE);
        app.setAdditionalProfiles(profiles);
        try (ConfigurableApplicationContext context = app.run("--spring.main.banner-mode=off")) {
            return context.getEnvironment().getProperty(KEY, "");
        }
    }

    @Test
    @DisplayName("기본·prod 프로필: 화이트리스트가 비어 있다 → 시연용 예외가 동작하지 않음")
    void emptyOutsideDemo() {
        assertThat(whitelist()).isBlank();
        assertThat(whitelist("prod")).isBlank();
    }

    @Test
    @DisplayName("demo 프로필: 시드 정비소의 가짜 번호만(07 7.1)")
    void demoHasSeedNumbersOnly() {
        assertThat(whitelist("demo")).isEqualTo("0000000001,0000000002");
    }
}
