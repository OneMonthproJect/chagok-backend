package com.wanted.chagok.domain.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.wanted.chagok.domain.account.service.LoginAttemptLimiter;
import com.wanted.chagok.domain.account.service.LoginAttemptLimiter.AccountKey;
import com.wanted.chagok.domain.account.service.LoginAttemptLimiter.Scope;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.global.error.TooManyRequestsException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 로그인 시도 제한 규칙 (08 0.1, 05 POL-10, D-97). 시험 작업은 한도를 크게 두므로(build.gradle) 여기서 기본값(5회·5분·15분·30회·1분)을
 * 직접 넣어 본다 (chagok-docs#319 PM 리뷰 비차단 1).
 */
class LoginAttemptLimiterTest {

    /** 시험에서 시각을 옮기는 시계. */
    static final class MovableClock extends Clock {
        private Instant now;

        MovableClock(Instant start) {
            this.now = start;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private final MovableClock clock = new MovableClock(Instant.parse("2026-12-02T01:00:00Z"));

    private LoginAttemptLimiter defaults() {
        return limiter(10_000);
    }

    private LoginAttemptLimiter limiter(int maxEntries) {
        return new LoginAttemptLimiter(clock, 5, Duration.ofMinutes(5), Duration.ofMinutes(15), 30, Duration.ofMinutes(1), maxEntries);
    }

    private static AccountKey staff(long id) {
        return AccountKey.of(Scope.STAFF, id, "ignored");
    }

    /** 없는 아이디: 실제로는 AuthService가 DB 비교 키(collationKeyOf)를 넘긴다. 여기서는 그 키를 직접 준다 */
    private static AccountKey unknown(String unknownKey) {
        return AccountKey.of(Scope.STAFF, null, unknownKey);
    }

    private static void failTimes(LoginAttemptLimiter limiter, AccountKey key, int times) {
        for (int i = 0; i < times; i++) {
            limiter.checkAccount(key);
            limiter.recordFailure(key);
        }
    }

    private static TooManyRequestsException limitedOf(Runnable call) {
        Throwable thrown = org.assertj.core.api.Assertions.catchThrowable(call::run);
        assertThat(thrown).isInstanceOf(TooManyRequestsException.class);
        TooManyRequestsException e = (TooManyRequestsException) thrown;
        assertThat(e.code()).isEqualTo(ErrorCode.LOGIN_TOO_MANY_ATTEMPTS);
        return e;
    }

    @Test
    @DisplayName("계정 기준: 연속 4회 실패까지는 그대로, 5회째 실패 뒤부터 5분 동안 429 (Retry-After 300초)")
    void accountLocksAfterFiveFailures() {
        LoginAttemptLimiter limiter = defaults();
        failTimes(limiter, staff(1), 4);
        assertThatCode(() -> limiter.checkAccount(staff(1))).doesNotThrowAnyException();

        limiter.recordFailure(staff(1));

        assertThat(limitedOf(() -> limiter.checkAccount(staff(1))).retryAfterSeconds()).isEqualTo(300);
        clock.advance(Duration.ofSeconds(299).plusMillis(1));
        assertThat(limitedOf(() -> limiter.checkAccount(staff(1))).retryAfterSeconds()).isEqualTo(1);
    }

    @Test
    @DisplayName("제한 시간이 지나면 풀리고, 그 뒤 실패는 1회부터 다시 센다 (영구 잠금 없음)")
    void lockExpiresAndCountRestarts() {
        LoginAttemptLimiter limiter = defaults();
        failTimes(limiter, staff(1), 5);
        clock.advance(Duration.ofMinutes(5));

        assertThatCode(() -> limiter.checkAccount(staff(1))).doesNotThrowAnyException();
        failTimes(limiter, staff(1), 4);
        assertThatCode(() -> limiter.checkAccount(staff(1))).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("로그인에 성공하면 그 계정 기록을 지운다 (4회 실패 → 성공 → 4회 실패해도 제한 없음)")
    void successClearsFailures() {
        LoginAttemptLimiter limiter = defaults();
        failTimes(limiter, staff(1), 4);
        limiter.recordSuccess(staff(1));
        failTimes(limiter, staff(1), 4);

        assertThatCode(() -> limiter.checkAccount(staff(1))).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("마지막 실패 뒤 15분이 지나면 기록을 지운다 (연속이 끊김)")
    void failuresExpireAfterTtl() {
        LoginAttemptLimiter limiter = defaults();
        failTimes(limiter, staff(1), 4);
        clock.advance(Duration.ofMinutes(15));
        failTimes(limiter, staff(1), 4);

        assertThatCode(() -> limiter.checkAccount(staff(1))).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("없는 아이디도 똑같이 세고 같은 429를 준다")
    void unknownLoginIdIsCountedTheSame() {
        LoginAttemptLimiter limiter = defaults();
        failTimes(limiter, unknown("6E6F626F6479"), 5);

        TooManyRequestsException e = limitedOf(() -> limiter.checkAccount(unknown("6E6F626F6479")));
        assertThat(e.retryAfterSeconds()).isEqualTo(300);
        assertThat(e.code().message()).isEqualTo(ErrorCode.LOGIN_TOO_MANY_ATTEMPTS.message());
    }

    @Test
    @DisplayName("없는 아이디 키는 받은 비교 키 그대로 쓴다(바꾸지 않음) — 같은 아이디 판정은 DB 콜레이션이 한다(AuthServiceDbTest)")
    void unknownKeyIsUsedAsGiven() {
        LoginAttemptLimiter limiter = defaults();
        failTimes(limiter, unknown("K1"), 5);

        limitedOf(() -> limiter.checkAccount(unknown("K1")));
        assertThatCode(() -> limiter.checkAccount(unknown("k1"))).doesNotThrowAnyException();
        assertThat(unknown("K1").value()).isEqualTo("STAFF:K1");
    }

    @Test
    @DisplayName("다른 계정, 그리고 01(STAFF)과 02(ADMIN)의 같은 id는 서로 영향이 없다")
    void keysAreIndependent() {
        LoginAttemptLimiter limiter = defaults();
        failTimes(limiter, staff(1), 5);

        assertThatCode(() -> limiter.checkAccount(staff(2))).doesNotThrowAnyException();
        assertThatCode(() -> limiter.checkAccount(AccountKey.of(Scope.ADMIN, 1L, "x"))).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("IP 기준: 1분에 30회까지는 그대로, 31회째부터 그 창이 끝날 때까지 429. 창이 지나면 다시 센다. 다른 IP는 영향 없음")
    void ipWindow() {
        LoginAttemptLimiter limiter = defaults();
        for (int i = 0; i < 30; i++) {
            limiter.checkIp("10.0.0.1");
        }
        clock.advance(Duration.ofSeconds(20));

        assertThat(limitedOf(() -> limiter.checkIp("10.0.0.1")).retryAfterSeconds()).isEqualTo(40);
        assertThatCode(() -> limiter.checkIp("10.0.0.2")).doesNotThrowAnyException();

        clock.advance(Duration.ofSeconds(40));
        assertThatCode(() -> limiter.checkIp("10.0.0.1")).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("메모리 상한(비차단 2): 없는 아이디를 무더기로 보내도 실제 계정의 기록이 밀려나지 않는다 — 표가 따로다")
    void unknownFloodDoesNotEvictKnownAccounts() {
        LoginAttemptLimiter limiter = limiter(3);
        failTimes(limiter, staff(1), 5);
        for (int i = 0; i < 100; i++) {
            limiter.recordFailure(unknown("flood_" + i));
        }

        limitedOf(() -> limiter.checkAccount(staff(1)));
    }

    @Test
    @DisplayName("메모리 상한(비차단 2): 가득 차면 제한 중이 아닌 가장 오래된 기록만 지우고, 제한 중인 기록은 만료 전에 지우지 않는다")
    void lockedEntriesSurviveEviction() {
        LoginAttemptLimiter limiter = limiter(2);
        failTimes(limiter, staff(1), 5);           // 제한 중
        clock.advance(Duration.ofSeconds(1));
        failTimes(limiter, staff(2), 1);           // 제한 아님, 가장 오래된 비제한 기록
        clock.advance(Duration.ofSeconds(1));
        failTimes(limiter, staff(3), 1);           // 자리가 없어 staff(2)를 지우고 들어감

        limitedOf(() -> limiter.checkAccount(staff(1)));
        failTimes(limiter, staff(2), 4);           // staff(2)는 지워졌으므로 4회로는 제한되지 않는다
        assertThatCode(() -> limiter.checkAccount(staff(2))).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("메모리 상한: 모두 제한 중이면 새 키는 기록하지 않는다(상한을 넘겨 늘지 않음), 기존 제한은 그대로")
    void fullOfLockedSkipsNewKeys() {
        LoginAttemptLimiter limiter = limiter(1);
        failTimes(limiter, staff(1), 5);
        failTimes(limiter, staff(2), 10);

        limitedOf(() -> limiter.checkAccount(staff(1)));
        assertThatCode(() -> limiter.checkAccount(staff(2))).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("동시 요청: 같은 계정의 실패 100건을 동시에 기록해도 정확히 센다 (한도 100이면 잠김, 101이면 아님)")
    void concurrentFailuresAreCountedExactly() throws InterruptedException {
        LoginAttemptLimiter atLimit = new LoginAttemptLimiter(clock, 100, Duration.ofMinutes(5), Duration.ofMinutes(15), 30,
            Duration.ofMinutes(1), 10_000);
        LoginAttemptLimiter belowLimit = new LoginAttemptLimiter(clock, 101, Duration.ofMinutes(5), Duration.ofMinutes(15), 30,
            Duration.ofMinutes(1), 10_000);
        ExecutorService pool = Executors.newFixedThreadPool(16);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(200);
        for (int i = 0; i < 100; i++) {
            pool.submit(() -> {
                await(start);
                atLimit.recordFailure(staff(1));
                done.countDown();
            });
            pool.submit(() -> {
                await(start);
                belowLimit.recordFailure(staff(1));
                done.countDown();
            });
        }
        start.countDown();
        assertThat(done.await(10, TimeUnit.SECONDS)).isTrue();
        pool.shutdownNow();

        limitedOf(() -> atLimit.checkAccount(staff(1)));
        assertThatCode(() -> belowLimit.checkAccount(staff(1))).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("설정값이 0 이하이면 서버가 뜨지 않는다 (잘못된 운영 설정으로 제한이 꺼지지 않게)")
    void rejectsInvalidSettings() {
        assertThatThrownBy(() -> new LoginAttemptLimiter(clock, 0, Duration.ofMinutes(5), Duration.ofMinutes(15), 30,
            Duration.ofMinutes(1), 10)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new LoginAttemptLimiter(clock, 5, Duration.ZERO, Duration.ofMinutes(15), 30,
            Duration.ofMinutes(1), 10)).isInstanceOf(IllegalArgumentException.class);
    }

    // ---- 개선 스터디 2회차 영역 3: 커버리지 리포트에서 한 번도 실행되지 않은 분기(설정값 4종, IP 없음, IP 표가 가득 참)를 시험으로 고정한다 ----

    @Test
    @DisplayName("설정값 여섯 개 각각: 0·음수·빈 값이면 서버가 뜨지 않는다 (하나만 빠져도 그 제한이 꺼질 수 있으므로 하나씩 본다)")
    void rejectsEachInvalidSetting() {
        Duration m5 = Duration.ofMinutes(5);
        Duration m15 = Duration.ofMinutes(15);
        Duration m1 = Duration.ofMinutes(1);
        List<Runnable> invalid = List.of(
            () -> new LoginAttemptLimiter(clock, 5, m5, m15, 0, m1, 10),                    // IP 한도 0
            () -> new LoginAttemptLimiter(clock, 5, m5, m15, 30, m1, 0),                    // 표 상한 0
            () -> new LoginAttemptLimiter(clock, 5, null, m15, 30, m1, 10),                 // 잠금 시간 없음
            () -> new LoginAttemptLimiter(clock, 5, Duration.ofSeconds(-1), m15, 30, m1, 10), // 잠금 시간 음수
            () -> new LoginAttemptLimiter(clock, 5, m5, Duration.ZERO, 30, m1, 10),         // 실패 기록 유지 0
            () -> new LoginAttemptLimiter(clock, 5, m5, m15, 30, Duration.ZERO, 10));       // IP 창 0
        for (int i = 0; i < invalid.size(); i++) {
            assertThatThrownBy(invalid.get(i)::run).as("case " + i).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    @DisplayName("IP를 알 수 없는 요청(null)도 하나의 키로 같이 세어 31회째부터 429 — 빈 IP로 제한을 피할 수 없다")
    void nullIpIsCountedAsOneKey() {
        LoginAttemptLimiter limiter = defaults();
        for (int i = 0; i < 30; i++) {
            limiter.checkIp(null);
        }
        limitedOf(() -> limiter.checkIp(null));
        assertThatCode(() -> limiter.checkIp("10.0.0.9")).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("IP 표가 가득 차고 모두 제한 중이면: 새 IP는 기록하지 않고 통과(문서의 LIMIT), 이미 제한 중인 IP는 창이 끝날 때까지 그대로 429")
    void fullIpTableKeepsExistingLimits() {
        LoginAttemptLimiter limiter = limiter(1);
        for (int i = 0; i < 31; i++) {
            try {
                limiter.checkIp("10.0.0.1");
            } catch (TooManyRequestsException ignored) {
                // 31회째는 429
            }
        }
        for (int i = 0; i < 40; i++) {
            assertThatCode(() -> limiter.checkIp("10.0.0.2")).doesNotThrowAnyException(); // 표에 자리가 없어 세지 않음
        }
        limitedOf(() -> limiter.checkIp("10.0.0.1"));

        clock.advance(Duration.ofMinutes(1)); // 제한 창이 끝나면 자리가 나서 새 IP도 다시 센다
        for (int i = 0; i < 30; i++) {
            limiter.checkIp("10.0.0.2");
        }
        limitedOf(() -> limiter.checkIp("10.0.0.2"));
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
