package com.wanted.chagok.domain.shop.service;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/**
 * PM 리뷰 chagok-backend#211 3: 실제 설정 파일(application·application-prod·application-demo.yaml)로 {@link DemoWhitelistGuard}만 띄워
 * {@code prod,demo}를 함께 켜면 기동하지 않고, demo·prod·기본은 각각 기동하는지 확인한다. DB가 필요 없다.
 */
class DemoWhitelistGuardTest {

    @Configuration(proxyBeanMethods = false)
    @Import(DemoWhitelistGuard.class)
    static class GuardOnly {
    }

    private static void run(String... profiles) {
        SpringApplication app = new SpringApplication(GuardOnly.class);
        app.setWebApplicationType(WebApplicationType.NONE);
        app.setAdditionalProfiles(profiles);
        try (ConfigurableApplicationContext ignored = app.run("--spring.main.banner-mode=off")) {
            // 기동만 확인
        }
    }

    @Test
    @DisplayName("prod + demo를 함께 켜면 시연용 예외 번호가 살아 있어 기동하지 않는다")
    void prodWithDemoFails() {
        assertThatThrownBy(() -> run("prod", "demo"))
            .hasRootCauseInstanceOf(IllegalStateException.class)
            .rootCause().hasMessageContaining("demo-whitelist must be empty with the prod profile");
    }

    @Test
    @DisplayName("기본·prod·demo 하나씩은 기동한다")
    void singleProfilesStart() {
        assertThatCode(() -> run()).doesNotThrowAnyException();
        assertThatCode(() -> run("prod")).doesNotThrowAnyException();
        assertThatCode(() -> run("demo")).doesNotThrowAnyException();
    }
}
