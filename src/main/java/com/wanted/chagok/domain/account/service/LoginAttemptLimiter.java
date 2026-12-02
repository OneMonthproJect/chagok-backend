package com.wanted.chagok.domain.account.service;

import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.global.error.TooManyRequestsException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.Locale;
import java.text.Normalizer;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 로그인 시도 제한 (01·02, 08 0.1, 05 POL-10, D-97). {@link AuthService}만 쓴다.
 *
 * <ul>
 *   <li><b>접속 IP 기준</b>: 형식 검증을 통과한 01·02 요청을 IP마다 합쳐 센다(성공·실패 모두). 창(기본 1분) 안에서 한도(기본 30)를
 *       넘으면 그 창이 끝날 때까지 429. IP는 서버가 받은 연결 주소만 쓴다 — {@code X-Forwarded-For} 같은 헤더는 믿지 않는다</li>
 *   <li><b>계정 기준</b>: 01·02를 따로 센다. 있는 계정은 계정 id, 없는 아이디는 받은 아이디를 호환 분해(NFKD)·결합 부호 제거·소문자로
 *       바꾼 값 — DB 콜레이션 {@code utf8mb4_0900_ai_ci}(악센트·전각·대소문자 무시, D-72)와 같게 보려는 것이다. 그러지 않으면
 *       {@code ówner_a}로 5회 틀린 뒤 {@code owner_a}를 보내 429/401 차이로 계정 존재가 드러난다(chagok-backend#200 자가 점검). <b>없는 아이디도 똑같이 센다</b>
 *       (제한 응답으로 계정 존재가 드러나지 않게). {@code LOGIN_FAILED}가 연속 한도(기본 5)에 닿으면 그 뒤 잠금 시간(기본 5분) 동안
 *       비밀번호를 확인하지 않고 429. 마지막 실패 뒤 기본 15분이 지나면 기록을 지우고, 로그인에 성공하면 그 계정 기록을 지운다.
 *       영구 잠금은 없다</li>
 *   <li><b>메모리 상한</b>: 기록 종류(IP·실제 계정·없는 아이디)마다 최대 {@code max-entries}개(기본 10,000). 가득 차면 만료된 기록부터
 *       지우고, 그래도 차 있으면 <b>제한 중이 아닌</b> 가장 오래된 기록을 지운다. 제한 중인 기록은 만료 전에 지우지 않고, 지울 것이 없으면
 *       새 키를 기록하지 않는다. 실제 계정과 없는 아이디를 따로 두어, 없는 아이디를 무더기로 보내도 실제 계정의 기록이 밀려나지 않는다
 *       (chagok-docs#319 PM 리뷰 비차단 2)</li>
 * </ul>
 *
 * <p>LIMIT: 서버 메모리라 재시작하면 모두 풀리고, 서버를 여러 대 두면 대마다 따로 센다(11 5장). 크기 검사는 동시 요청에서 약간 넘칠 수 있다(대략
 * 상한). 같은 계정의 동시 실패는 {@code compute}로 정확히 세지만, 한도 직전에 동시에 들어온 요청 몇 개는 비밀번호 확인까지 갈 수 있다 —
 * IP 한도가 함께 막는다.
 */
@Component
public class LoginAttemptLimiter {

    private static final Logger log = LoggerFactory.getLogger(LoginAttemptLimiter.class);

    private final Clock clock;
    private final int accountMaxFailures;
    private final Duration accountLock;
    private final Duration accountFailureTtl;
    private final int ipMaxRequests;
    private final Duration ipWindow;
    private final int maxEntries;

    private final Map<String, Window> ips = new ConcurrentHashMap<>();
    private final Map<String, Failures> knownAccounts = new ConcurrentHashMap<>();
    private final Map<String, Failures> unknownLoginIds = new ConcurrentHashMap<>();

    public LoginAttemptLimiter(Clock clock,
        @Value("${chagok.login-limit.account-max-failures}") int accountMaxFailures,
        @Value("${chagok.login-limit.account-lock}") Duration accountLock,
        @Value("${chagok.login-limit.account-failure-ttl}") Duration accountFailureTtl,
        @Value("${chagok.login-limit.ip-max-requests}") int ipMaxRequests,
        @Value("${chagok.login-limit.ip-window}") Duration ipWindow,
        @Value("${chagok.login-limit.max-entries}") int maxEntries) {
        if (accountMaxFailures < 1 || ipMaxRequests < 1 || maxEntries < 1
            || !isPositive(accountLock) || !isPositive(accountFailureTtl) || !isPositive(ipWindow)) {
            throw new IllegalArgumentException("chagok.login-limit.* 값은 모두 1 이상(시간은 0보다 큼)이어야 한다");
        }
        this.clock = clock;
        this.accountMaxFailures = accountMaxFailures;
        this.accountLock = accountLock;
        this.accountFailureTtl = accountFailureTtl;
        this.ipMaxRequests = ipMaxRequests;
        this.ipWindow = ipWindow;
        this.maxEntries = maxEntries;
    }

    /** 01과 02의 계정 기록을 나눈다. */
    public enum Scope { STAFF, ADMIN }

    /** 계정 기준 기록의 키. {@code accountId}가 없으면(없는 아이디) 받은 아이디의 소문자로 센다. */
    public record AccountKey(Scope scope, boolean known, String value) {

        private static final Pattern COMBINING_MARKS = Pattern.compile("\\p{M}+");

        public static AccountKey of(Scope scope, Long accountId, String loginId) {
            return accountId != null
                ? new AccountKey(scope, true, scope + ":" + accountId)
                : new AccountKey(scope, false, scope + ":" + normalize(loginId));
        }

        /** 악센트·전각·대소문자 차이를 없앤다(ai_ci 근사). 계정 아이디는 {@code [a-z0-9_]}(05 11장)라 이것으로 충분하다. */
        static String normalize(String loginId) {
            String decomposed = Normalizer.normalize(loginId, Normalizer.Form.NFKD);
            return COMBINING_MARKS.matcher(decomposed).replaceAll("").toLowerCase(Locale.ROOT);
        }
    }

    /** IP 기준: 이 요청을 세고 한도를 넘었으면 429. 01·02 모두 형식 검증을 통과한 뒤에 부른다. */
    public void checkIp(String clientIp) {
        Instant now = clock.instant();
        String key = clientIp == null ? "" : clientIp;
        if (!ips.containsKey(key) && !makeRoom(ips, now)) {
            log.warn("login limit: ip table full, request not counted");
            return;
        }
        Window window = ips.compute(key, (k, old) -> old == null || old.expired(now) ? new Window(now.plus(ipWindow), 1, ipMaxRequests) : old.next());
        if (window.count() > ipMaxRequests) {
            throw limited(window.end(), now);
        }
    }

    /** 계정 기준: 제한 중이면 429. 비밀번호를 확인하기 전에 부른다. */
    public void checkAccount(AccountKey key) {
        Instant now = clock.instant();
        Failures failures = tableOf(key).get(key.value());
        if (failures != null && failures.locked(now)) {
            throw limited(failures.lockedUntil(), now);
        }
    }

    /** {@code LOGIN_FAILED}일 때만 부른다. 정지·비활성(비밀번호는 맞음)은 세지 않는다. */
    public void recordFailure(AccountKey key) {
        Instant now = clock.instant();
        Map<String, Failures> table = tableOf(key);
        if (!table.containsKey(key.value()) && !makeRoom(table, now)) {
            log.warn("login limit: {} account table full, failure not recorded", key.known() ? "known" : "unknown");
            return;
        }
        Failures updated = table.compute(key.value(), (k, old) -> {
            int count = old == null || old.expired(now) ? 1 : old.count() + 1;
            Instant lockedUntil = count >= accountMaxFailures ? now.plus(accountLock) : null;
            Instant expiresAt = lockedUntil != null ? lockedUntil : now.plus(accountFailureTtl);
            return new Failures(count, now, lockedUntil, expiresAt);
        });
        if (updated.lockedUntil() != null && updated.count() == accountMaxFailures) {
            log.info("login limit: account locked ({})", key.scope());
        }
    }

    /** 로그인 성공(200)이면 그 계정 기록을 지운다. */
    public void recordSuccess(AccountKey key) {
        tableOf(key).remove(key.value());
    }

    private Map<String, Failures> tableOf(AccountKey key) {
        return key.known() ? knownAccounts : unknownLoginIds;
    }

    /** 새 키를 넣을 자리를 만든다. 만료 → 제한 중이 아닌 가장 오래된 것 순으로 지우고, 지울 것이 없으면 false. */
    private <T extends Entry> boolean makeRoom(Map<String, T> table, Instant now) {
        if (table.size() < maxEntries) {
            return true;
        }
        table.values().removeIf(entry -> entry.expired(now));
        if (table.size() < maxEntries) {
            return true;
        }
        return table.entrySet().stream()
            .filter(e -> !e.getValue().locked(now))
            .min(Comparator.comparing(e -> e.getValue().touchedAt()))
            .map(e -> table.remove(e.getKey(), e.getValue()))
            .orElse(false);
    }

    private static TooManyRequestsException limited(Instant until, Instant now) {
        long millis = Math.max(0, Duration.between(now, until).toMillis());
        return new TooManyRequestsException(ErrorCode.LOGIN_TOO_MANY_ATTEMPTS, (millis + 999) / 1000);
    }

    private static boolean isPositive(Duration duration) {
        return duration != null && !duration.isNegative() && !duration.isZero();
    }

    private sealed interface Entry permits Window, Failures {
        boolean expired(Instant now);

        boolean locked(Instant now);

        Instant touchedAt();
    }

    /** IP 고정 창: 창이 끝나는 시각, 그 안의 요청 수, 한도. 한도를 넘은 창은 끝날 때까지 「제한 중」이라 지우지 않는다. */
    private record Window(Instant end, int count, int max) implements Entry {

        Window next() {
            return new Window(end, count + 1, max);
        }

        @Override
        public boolean expired(Instant now) {
            return !now.isBefore(end);
        }

        @Override
        public boolean locked(Instant now) {
            return count > max && now.isBefore(end);
        }

        @Override
        public Instant touchedAt() {
            return end;
        }
    }

    /** 계정 연속 실패: 횟수·마지막 실패·잠금 끝·기록 만료. */
    private record Failures(int count, Instant lastFailure, Instant lockedUntil, Instant expiresAt) implements Entry {

        @Override
        public boolean expired(Instant now) {
            return !now.isBefore(expiresAt);
        }

        @Override
        public boolean locked(Instant now) {
            return lockedUntil != null && now.isBefore(lockedUntil);
        }

        @Override
        public Instant touchedAt() {
            return lastFailure;
        }
    }
}
