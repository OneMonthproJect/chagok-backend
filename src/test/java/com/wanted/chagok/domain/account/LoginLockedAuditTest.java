package com.wanted.chagok.domain.account;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.wanted.chagok.domain.account.service.LoginAttemptLimiter;
import com.wanted.chagok.domain.account.service.LoginAttemptLimiter.AccountKey;
import com.wanted.chagok.domain.account.service.LoginAttemptLimiter.Scope;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/**
 * 감사 로그 {@code LOGIN_LOCKED}는 계정 잠금이 <b>시작할 때 한 번만</b> 남고(D-97 S2 계약 B장 ⑤·⑩), 있는 계정은 {@code target=staff:{id}},
 * 없는 아이디는 {@code target=-}이며 입력한 loginId·그 정규화 값은 줄에 없다(ⓖ). 시험 설정은 한도를 크게 잡아 두므로(build.gradle)
 * 한도 5를 직접 만든 한도기로 본다({@code LoginAttemptLimiterTest}와 같은 방식).
 */
class LoginLockedAuditTest {

    private final Logger audit = (Logger) LoggerFactory.getLogger("chagok.audit");
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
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

    private static LoginAttemptLimiter limiter() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-03T00:00:00Z"), ZoneId.of("Asia/Seoul"));
        return new LoginAttemptLimiter(clock, 5, Duration.ofMinutes(5), Duration.ofMinutes(15), 30, Duration.ofMinutes(1), 10_000);
    }

    @Test
    @DisplayName("있는 계정: 5번째 실패에서 한 번만 target=staff:{id}, 그 뒤 실패를 더 기록해도 줄이 늘지 않는다")
    void knownAccountLocksOnce() {
        LoginAttemptLimiter limiter = limiter();
        AccountKey key = AccountKey.of(Scope.STAFF, 42L, "owner_a");

        for (int i = 0; i < 4; i++) {
            limiter.recordFailure(key);
        }
        assertThat(lines()).as("한도 전에는 줄 없음").isEmpty();

        limiter.recordFailure(key);
        limiter.recordFailure(key);
        limiter.recordFailure(key);

        assertThat(lines()).containsExactly(
            "event=LOGIN_LOCKED result=DENIED actor=anonymous role=- shop=- target=staff:42 reason=LOGIN_TOO_MANY_ATTEMPTS");
    }

    @Test
    @DisplayName("IP 한도 429는 감사 줄을 만들지 않는다 (계약 ⑥)")
    void ipLimitLeavesNoLine() {
        LoginAttemptLimiter limiter = new LoginAttemptLimiter(
            Clock.fixed(Instant.parse("2026-12-03T00:00:00Z"), ZoneId.of("Asia/Seoul")),
            5, Duration.ofMinutes(5), Duration.ofMinutes(15), 2, Duration.ofMinutes(1), 10_000);

        limiter.checkIp("10.0.0.1");
        limiter.checkIp("10.0.0.1");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> limiter.checkIp("10.0.0.1")).isNotNull();

        assertThat(lines()).isEmpty();
    }

    @Test
    @DisplayName("서비스 관리자 계정은 target=admin:{id}, 없는 아이디는 target=- 이고 입력한 loginId가 줄에 없다")
    void adminAndUnknownTargets() {
        LoginAttemptLimiter limiter = limiter();
        AccountKey admin = AccountKey.of(Scope.ADMIN, 7L, "root_admin");
        AccountKey unknown = AccountKey.of(Scope.STAFF, null, "Nobody_Xyz");

        for (int i = 0; i < 5; i++) {
            limiter.recordFailure(admin);
            limiter.recordFailure(unknown);
        }

        assertThat(lines()).containsExactly(
            "event=LOGIN_LOCKED result=DENIED actor=anonymous role=- shop=- target=admin:7 reason=LOGIN_TOO_MANY_ATTEMPTS",
            "event=LOGIN_LOCKED result=DENIED actor=anonymous role=- shop=- target=- reason=LOGIN_TOO_MANY_ATTEMPTS");
        assertThat(String.join("\n", lines()).toLowerCase()).doesNotContain("nobody", "xyz", "root_admin");
    }
}
