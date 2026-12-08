package com.wanted.chagok.domain.shop.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.turbo.TurboFilter;
import ch.qos.logback.core.spi.FilterReply;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.LoggerFactory;
import org.slf4j.Marker;
import org.springframework.stereotype.Component;

/**
 * 같은 사업자등록번호 동시 저장에서 진 요청은 Hibernate가 DB 메시지를 그대로 남긴다:
 * {@code Duplicate entry '<번호>' for key 'shop.uk_shop_brn_key'}(로거 {@code org.hibernate.orm.jdbc.error}).
 * 이 한 줄만 막아 로그에 실제 번호가 남지 않게 한다(chagok-backend#306 DB 리뷰). 응답은 {@link BrnDuplicateCheck#guard}가 409로 바꾸고,
 * 경합이 있었다는 사실은 그쪽이 번호 없이 남긴다. 다른 제약 위반 메시지와 {@code ErrorCode: 1062} 줄은 그대로 둔다.
 */
@Component
class BrnRaceLogFilter extends TurboFilter {

    static final String HIBERNATE_JDBC_ERROR = "org.hibernate.orm.jdbc.error";

    @Override
    public FilterReply decide(Marker marker, Logger logger, Level level, String format, Object[] params, Throwable t) {
        if (format != null && HIBERNATE_JDBC_ERROR.equals(logger.getName()) && format.contains(BrnDuplicateCheck.BRN_UNIQUE)) {
            return FilterReply.DENY;
        }
        return FilterReply.NEUTRAL;
    }

    @PostConstruct
    void register() {
        if (LoggerFactory.getILoggerFactory() instanceof LoggerContext context && !context.getTurboFilterList().contains(this)) {
            setName("brn-race-log-filter");
            start();
            context.addTurboFilter(this);
        }
    }

    @PreDestroy
    void unregister() {
        if (LoggerFactory.getILoggerFactory() instanceof LoggerContext context) {
            context.getTurboFilterList().remove(this);
        }
        stop();
    }
}
