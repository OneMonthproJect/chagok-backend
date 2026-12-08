package com.wanted.chagok.domain.account.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.wanted.chagok.domain.account.service.LoginAttemptLimiter.AccountKey;
import com.wanted.chagok.domain.account.service.LoginAttemptLimiter.Scope;
import com.wanted.chagok.global.error.TooManyRequestsException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 가득 찬 표에서 지울 기록 찾기 (08 0.1 ④, chagok-backend#201 PM 사후 리뷰 minor 1). 새 키마다 표 전체를 훑지 않으면서
 * 「만료된 것부터, 그다음 제한 중이 아닌 가장 오래된 것, 제한 중인 것은 만료 전에 지우지 않음」을 지키는지 본다.
 * 훑은 횟수는 {@link LoginAttemptLimiter#scansOf}(패키지 안 시험용)로 센다. 기본 규칙 시험은 {@code LoginAttemptLimiterTest}.
 */
class LoginAttemptLimiterEvictionTest {

    private final MovableClock clock = new MovableClock(Instant.parse("2026-12-03T00:00:00Z"));

    private LoginAttemptLimiter limiter(int maxEntries) {
        return new LoginAttemptLimiter(clock, 5, Duration.ofMinutes(5), Duration.ofMinutes(15), 30, Duration.ofMinutes(1), maxEntries);
    }

    private static AccountKey staff(long id) {
        return AccountKey.of(Scope.STAFF, id, "ignored");
    }

    private static void fail(LoginAttemptLimiter limiter, AccountKey key, int times) {
        for (int i = 0; i < times; i++) {
            limiter.checkAccount(key);
            limiter.recordFailure(key);
        }
    }

    private static boolean locked(LoginAttemptLimiter limiter, AccountKey key) {
        try {
            limiter.checkAccount(key);
            return false;
        } catch (TooManyRequestsException e) {
            return true;
        }
    }

    @Test
    @DisplayName("가득 찬 표에 새 키 100개: 표 전체는 한 번만 훑고, 가장 오래된 기록부터 차례로 지운다")
    void evictsOldestFirstWithOneScan() {
        LoginAttemptLimiter limiter = limiter(100);
        for (long id = 1; id <= 100; id++) {           // 1이 가장 오래됨, 모두 4회(제한 아님)
            fail(limiter, staff(id), 4);
            clock.advance(Duration.ofSeconds(1));
        }
        for (long id = 101; id <= 150; id++) {          // 새 키 50개 → 1~50이 지워져야 한다
            fail(limiter, staff(id), 1);
        }

        assertThat(limiter.scansOf("known")).isEqualTo(1);
        // 남은 51~100은 한 번 더 틀리면 5회째로 제한되고(먼저 확인 — 아래 50을 다시 넣으면 그 자리로 51이 지워진다),
        // 지워진 1~50은 1회부터 다시 세므로 한 번 더 틀려도 제한되지 않는다
        fail(limiter, staff(51), 1);
        assertThat(locked(limiter, staff(51))).isTrue();
        fail(limiter, staff(50), 1);
        assertThat(locked(limiter, staff(50))).isFalse();
    }

    @Test
    @DisplayName("모두 제한 중이면 새 키는 기록하지 않고, 그 제한이 끝나기 전에는 다시 훑지 않는다 — 끝나면 훑어 자리를 만든다")
    void fullOfLockedDoesNotRescanUntilExpiry() {
        LoginAttemptLimiter limiter = limiter(3);
        for (long id = 1; id <= 3; id++) {
            fail(limiter, staff(id), 5);                 // 셋 다 5분 제한
        }
        for (long id = 10; id < 60; id++) {
            fail(limiter, staff(id), 1);                 // 자리가 없어 기록되지 않음
        }

        assertThat(limiter.scansOf("known")).isEqualTo(1);
        assertThat(locked(limiter, staff(1))).isTrue();
        assertThatCode(() -> fail(limiter, staff(10), 4)).doesNotThrowAnyException(); // 기록되지 않았으므로 제한 없음

        clock.advance(Duration.ofMinutes(5));            // 제한(=만료) 끝
        fail(limiter, staff(99), 5);
        assertThat(locked(limiter, staff(99))).isTrue(); // 만료된 기록을 지우고 들어감
        assertThat(locked(limiter, staff(1))).isFalse();
    }

    @Test
    @DisplayName("모두 제한 중일 때 훑어 자리가 났으면, 그 뒤 들어온 제한 아닌 키는 다음 새 키를 위해 지울 수 있다 (chagok-backend#215 PM 리뷰 1)")
    void roomAfterAllLockedScanDoesNotStayAllLocked() {
        LoginAttemptLimiter limiter = limiter(3);
        fail(limiter, staff(1), 5);                      // t0: 1 제한(t0+5분 만료)
        clock.advance(Duration.ofMinutes(4));
        fail(limiter, staff(2), 5);                      // t0+4분: 2·3 제한(t0+9분 만료)
        fail(limiter, staff(3), 5);
        clock.advance(Duration.ofMinutes(1));            // t0+5분: 1 만료
        fail(limiter, staff(4), 1);                      // 훑기: 1을 지움, 남은 2·3은 모두 제한 중 → 자리가 나서 4가 들어감(제한 아님)

        fail(limiter, staff(5), 5);                      // 가득 참 → 제한 아닌 4를 지우고 5를 세야 한다

        assertThat(locked(limiter, staff(5))).isTrue();
        assertThat(locked(limiter, staff(2))).isTrue();  // 제한 중인 기록은 만료 전에 지우지 않음
        assertThat(locked(limiter, staff(3))).isTrue();
    }

    @Test
    @DisplayName("훑을 때 제한 중이던 기록이 그 뒤 만료되면, 제한 중이 아닌 기록보다 먼저 지운다(만료된 것부터)")
    void expiredFormerlyLockedGoesBeforeOldestOpen() {
        LoginAttemptLimiter limiter = limiter(2);
        fail(limiter, staff(1), 5);                      // 제한 중, 5분 뒤 만료
        clock.advance(Duration.ofSeconds(1));
        fail(limiter, staff(2), 4);                      // 제한 아님, 15분 뒤 만료
        clock.advance(Duration.ofSeconds(1));
        fail(limiter, staff(3), 4);                      // 가득 참 → 훑기: 후보는 2뿐 → 2를 지움

        clock.advance(Duration.ofMinutes(5));            // 1의 제한(=만료) 끝
        fail(limiter, staff(4), 1);                      // 3이 아니라 만료된 1이 지워져야 한다

        fail(limiter, staff(3), 1);                      // 3은 남아 있었으므로 5회째 → 제한
        assertThat(locked(limiter, staff(3))).isTrue();
    }

    @Test
    @DisplayName("후보가 그사이 바뀌었으면(다시 틀림) 건너뛰고, 후보가 떨어지면 다시 훑는다")
    void staleCandidatesAreSkippedAndRescanned() {
        LoginAttemptLimiter limiter = limiter(2);
        fail(limiter, staff(1), 1);
        clock.advance(Duration.ofSeconds(1));
        fail(limiter, staff(2), 1);
        clock.advance(Duration.ofSeconds(1));
        fail(limiter, staff(3), 1);                      // 훑기 1: 후보 [1, 2] → 1 지움, 남은 후보 [2]
        clock.advance(Duration.ofSeconds(1));
        fail(limiter, staff(2), 1);                      // 2가 바뀜(후보 [2]는 낡음)
        clock.advance(Duration.ofSeconds(1));
        fail(limiter, staff(4), 1);                      // 낡은 후보 2를 건너뛰고 → 다시 훑어 가장 오래된 3을 지움

        assertThat(limiter.scansOf("known")).isEqualTo(2);
        fail(limiter, staff(2), 3);                      // 2는 남아 있었으므로 2+3 = 5회 → 제한
        assertThatThrownBy(() -> limiter.checkAccount(staff(2))).isInstanceOf(TooManyRequestsException.class);
        fail(limiter, staff(3), 4);                      // 3은 지워졌으므로 4회로는 제한 없음
        assertThat(locked(limiter, staff(3))).isFalse();
    }

    @Test
    @DisplayName("IP 표도 같다: 가득 찬 뒤 새 IP 50개에 표 전체는 한 번만 훑는다")
    void ipTableScansOnce() {
        LoginAttemptLimiter limiter = limiter(100);
        for (int i = 0; i < 100; i++) {
            limiter.checkIp("2001:db8::" + i);
            clock.advance(Duration.ofMillis(10));
        }
        for (int i = 100; i < 150; i++) {
            limiter.checkIp("2001:db8::" + i);
        }

        assertThat(limiter.scansOf("ip")).isEqualTo(1);
    }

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
}
