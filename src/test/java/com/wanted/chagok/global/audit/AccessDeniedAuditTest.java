package com.wanted.chagok.global.audit;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.global.error.GlobalExceptionHandler;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.AccessDeniedException;

/** ACCESS_DENIED의 두 번째 자리(서비스가 던진 403)는 FORBIDDEN만 남기고 같은 403인 다른 코드는 남기지 않는다 (확정본 ⓗ). */
class AccessDeniedAuditTest {

    private final Logger audit = (Logger) LoggerFactory.getLogger("chagok.audit");
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();
    private Level oldLevel;

    @BeforeEach
    void capture() {
        oldLevel = audit.getLevel();
        audit.setLevel(Level.INFO);
        appender.start();
        audit.addAppender(appender);
    }

    @AfterEach
    void release() {
        audit.detachAppender(appender);
        audit.setLevel(oldLevel);
    }

    private List<String> lines() {
        return appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    @Test
    @DisplayName("BusinessException(FORBIDDEN)·AccessDeniedException은 ACCESS_DENIED 한 줄씩")
    void forbiddenIsLogged() {
        handler.handleBusiness(new BusinessException(ErrorCode.FORBIDDEN));
        handler.handleAccessDenied(new AccessDeniedException("x"));

        assertThat(lines()).containsExactly(
            "event=ACCESS_DENIED result=DENIED actor=anonymous role=- shop=- target=- reason=FORBIDDEN",
            "event=ACCESS_DENIED result=DENIED actor=anonymous role=- shop=- target=- reason=FORBIDDEN");
    }

    @Test
    @DisplayName("같은 403이어도 수정 기간 만료·온보딩 코드는 남기지 않는다")
    void otherForbiddenCodesAreNot() {
        handler.handleBusiness(new BusinessException(ErrorCode.EDIT_PERIOD_EXPIRED));
        handler.handleBusiness(new BusinessException(ErrorCode.PASSWORD_CHANGE_REQUIRED));
        handler.handleBusiness(new BusinessException(ErrorCode.TERMS_AGREEMENT_REQUIRED));

        assertThat(lines()).isEmpty();
    }
}
