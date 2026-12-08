package com.wanted.chagok.global.config;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;

/**
 * Tomcat {@code Http11Processor}는 JVM마다 첫 요청 파싱 오류를 INFO로 남기며 요청 대상(경로·쿼리 문자열)을 그대로 싣는다 — 예: {@code ?q=}의 전화번호.
 * 그래서 이 로거는 WARN으로 둔다 (chagok-backend#312 LOG-1, 06 개인정보 로그). 실제 설정 파일을 프로필별로 읽어 띄운 뒤 Logback의
 * 유효 레벨을 본다. 빈 설정 클래스만 띄우므로 DB가 필요 없다.
 */
class TomcatParseLogLevelTest {

    // 첫 파싱 오류를 요청 원문과 함께 INFO로 남기는 Tomcat 로거들
    private static final String[] LOGGERS = {"org.apache.coyote.http11.Http11Processor", "org.apache.tomcat.util.http.parser.Cookie"};

    @Configuration(proxyBeanMethods = false)
    static class Empty {
    }

    @ParameterizedTest(name = "프로필 \"{0}\"")
    @ValueSource(strings = {"", "prod", "demo"})
    @DisplayName("Http11Processor·Cookie 파서는 WARN — 첫 파싱 오류의 INFO 로그(쿼리 문자열·쿠키 원문)가 남지 않는다")
    void http11ProcessorIsWarn(String profile) {
        SpringApplication app = new SpringApplication(Empty.class);
        app.setWebApplicationType(WebApplicationType.NONE);
        if (!profile.isEmpty()) {
            app.setAdditionalProfiles(profile);
        }
        try (ConfigurableApplicationContext context = app.run("--spring.main.banner-mode=off")) {
            LoggerContext logs = (LoggerContext) LoggerFactory.getILoggerFactory();
            for (String logger : LOGGERS) {
                assertThat(logs.getLogger(logger).getEffectiveLevel()).as(logger).isEqualTo(Level.WARN);
            }
        }
    }
}
