package com.wanted.chagok.domain.shop.service;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/** 경합에서 진 요청의 DB 메시지(실제 사업자등록번호 포함)만 로그에서 빠지고, 다른 줄은 그대로 남는다 (chagok-backend#306 DB 리뷰). */
class BrnRaceLogFilterTest {

    private final LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
    private final Logger jdbcError = context.getLogger(BrnRaceLogFilter.HIBERNATE_JDBC_ERROR);
    private final Logger other = context.getLogger("com.wanted.chagok.other");
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final BrnRaceLogFilter filter = new BrnRaceLogFilter();

    @BeforeEach
    void capture() {
        appender.start();
        jdbcError.addAppender(appender);
        other.addAppender(appender);
        filter.register();
    }

    @AfterEach
    void release() {
        filter.unregister();
        jdbcError.detachAppender(appender);
        other.detachAppender(appender);
    }

    @Test
    @DisplayName("uk_shop_brn_key 위반 메시지는 막고, 1062 코드 줄·다른 제약 메시지·다른 로거는 남긴다")
    void dropsOnlyBrnDuplicateMessage() {
        jdbcError.warn("HHH000247: ErrorCode: 1062, SQLState: 23000");
        jdbcError.warn("Duplicate entry '8352552543' for key 'shop.uk_shop_brn_key'");
        jdbcError.warn("Duplicate entry 'owner1' for key 'account.uk_account_login_id'");
        other.warn("Duplicate entry '8352552543' for key 'shop.uk_shop_brn_key'");

        assertThat(appender.list).extracting(ILoggingEvent::getFormattedMessage)
                .containsExactly(
                        "HHH000247: ErrorCode: 1062, SQLState: 23000",
                        "Duplicate entry 'owner1' for key 'account.uk_account_login_id'",
                        "Duplicate entry '8352552543' for key 'shop.uk_shop_brn_key'");
    }

    @Test
    @DisplayName("두 번 등록해도 필터는 하나만 걸린다")
    void registersOnce() {
        filter.register();
        assertThat(context.getTurboFilterList().stream().filter(f -> f == filter)).hasSize(1);
    }
}
