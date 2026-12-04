package com.wanted.chagok.domain.account.service;

import com.wanted.chagok.global.audit.AuditLog;
import com.wanted.chagok.global.audit.AuditLog.Actor;
import com.wanted.chagok.global.audit.AuditLog.Event;
import com.wanted.chagok.global.audit.AuditLog.Result;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.global.error.TooManyRequestsException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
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
 *   <li><b>계정 기준</b>: 01·02를 따로 센다. 있는 계정은 계정 id, 없는 아이디는 DB가 준 비교 키({@code collationKeyOf}: 로그인 아이디 비교
 *       콜레이션 {@code utf8mb4_0900_ai_ci}의 {@code WEIGHT_STRING}, D-72) — DB가 같은 아이디로 보는 값은 같은 키다. 그러지 않으면
 *       {@code nobody_x}로 5회 틀린 뒤 제로폭 문자를 붙인 {@code nobody_x}를 보내 429/401 차이로 계정 존재가 드러난다(chagok-backend#200,
 *       #201 PM 사후 리뷰). Java 정규화(NFKD 등)로는 콜레이션과 같아지지 않는다 — 실 MySQL 대조에서 1천 자 넘게 어긋났다. <b>없는 아이디도 똑같이 센다</b>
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
 *
 * <p>가득 찬 표에서 지울 기록 찾기({@link Table#makeRoom}): 새 키마다 표 전체를 훑지 않는다(IPv6 주소를 바꿔 가며 보내도 요청당 비용이 커지지
 * 않게, chagok-backend#201 PM 사후 리뷰 minor 1). 한 번 훑을 때 만료된 기록을 지우고 <b>제한 중이 아닌</b> 기록을 오래된 순으로 세운 후보
 * 목록을 만든 뒤, 그다음부터는 후보를 앞에서 하나씩 꺼내 지운다(그사이 바뀌었거나 제한 중이 된 후보는 건너뜀). 제한 중이 아닌 기록은 만료 시각이
 * 마지막 시각 + 고정 시간이라 오래된 순 = 만료 순이므로, 「만료된 것부터, 그다음 제한 중이 아닌 가장 오래된 것」이 그대로 지켜진다. 후보가 떨어지면
 * 다시 훑고, 훑은 뒤에도 가득 찬 채 모두 제한 중이면 가장 이른 만료 시각까지는 훑지 않고 기록하지 않는다. 훑기는 후보 수만큼의 지우기마다 한
 * 번이다. LIMIT: 표 대부분이 제한 중이고 자리가 하나씩만 나는 동안에는 제한 아닌 기록이 하나씩만 생기므로 새 키마다 훑을 수 있다(그래도
 * 제한 중인 기록은 지우지 않고, 「제한 아닌 것을 지움」 규칙이 우선 — chagok-backend#215 PM 리뷰 1).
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

    private final Table<Window> ips = new Table<>();
    private final Table<Failures> knownAccounts = new Table<>();
    private final Table<Failures> unknownLoginIds = new Table<>();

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

    /**
     * 계정 기준 기록의 키. {@code accountId}가 없으면(없는 아이디) {@code unknownKey}로 센다 — 호출하는 쪽이 DB 비교 키
     * ({@code StaffRepository#collationKeyOf})를 넘긴다. 여기서는 받은 값을 바꾸지 않는다.
     */
    public record AccountKey(Scope scope, boolean known, String value) {

        public static AccountKey of(Scope scope, Long accountId, String unknownKey) {
            return accountId != null
                ? new AccountKey(scope, true, scope + ":" + accountId)
                : new AccountKey(scope, false, scope + ":" + unknownKey);
        }
    }

    /** IP 기준: 이 요청을 세고 한도를 넘었으면 429. 01·02 모두 형식 검증을 통과한 뒤에 부른다. */
    public void checkIp(String clientIp) {
        Instant now = clock.instant();
        String key = clientIp == null ? "" : clientIp;
        if (!ips.map.containsKey(key) && !ips.makeRoom(now)) {
            log.warn("login limit: ip table full, request not counted");
            return;
        }
        Window window = ips.map.compute(key, (k, old) -> old == null || old.expired(now) ? new Window(now.plus(ipWindow), 1, ipMaxRequests) : old.next());
        if (window.count() > ipMaxRequests) {
            throw limited(window.end(), now);
        }
    }

    /** 계정 기준: 제한 중이면 429. 비밀번호를 확인하기 전에 부른다. */
    public void checkAccount(AccountKey key) {
        Instant now = clock.instant();
        Failures failures = tableOf(key).map.get(key.value());
        if (failures != null && failures.locked(now)) {
            throw limited(failures.lockedUntil(), now);
        }
    }

    /** {@code LOGIN_FAILED}일 때만 부른다. 정지·비활성(비밀번호는 맞음)은 세지 않는다. */
    public void recordFailure(AccountKey key) {
        Instant now = clock.instant();
        Table<Failures> table = tableOf(key);
        if (!table.map.containsKey(key.value()) && !table.makeRoom(now)) {
            log.warn("login limit: {} account table full, failure not recorded", key.known() ? "known" : "unknown");
            return;
        }
        Failures updated = table.map.compute(key.value(), (k, old) -> {
            int count = old == null || old.expired(now) ? 1 : old.count() + 1;
            Instant lockedUntil = count >= accountMaxFailures ? now.plus(accountLock) : null;
            Instant expiresAt = lockedUntil != null ? lockedUntil : now.plus(accountFailureTtl);
            return new Failures(count, now, lockedUntil, expiresAt);
        });
        if (updated.lockedUntil() != null && updated.count() == accountMaxFailures) {
            // 잠금 시작 한 번만 감사 줄로 남긴다(기존 「login limit: account locked」 줄을 대신함). 값은 계정 id뿐, 입력한 loginId는 없다
            AuditLog.log(Event.LOGIN_LOCKED, Result.DENIED, Actor.ANONYMOUS, targetOf(key), ErrorCode.LOGIN_TOO_MANY_ATTEMPTS.name());
        }
    }

    /** 감사 줄의 target: 있는 계정이면 {@code staff:{id}}·{@code admin:{id}}, 없는 아이디는 {@code -}(받은 loginId에서 만든 값은 절대 남기지 않는다). */
    private static String targetOf(AccountKey key) {
        return key.known() ? key.value().toLowerCase(Locale.ROOT) : AuditLog.NONE;
    }

    /** 로그인 성공(200)이면 그 계정 기록을 지운다. */
    public void recordSuccess(AccountKey key) {
        tableOf(key).map.remove(key.value());
    }

    /** 시험용: 그 기록 종류의 표를 통째로 훑은 횟수(가득 찬 표에서 새 키마다 훑지 않는지 본다). */
    int scansOf(String table) {
        return switch (table) {
            case "ip" -> ips.scans;
            case "known" -> knownAccounts.scans;
            default -> unknownLoginIds.scans;
        };
    }

    private Table<Failures> tableOf(AccountKey key) {
        return key.known() ? knownAccounts : unknownLoginIds;
    }

    /** 지울 후보 하나: 훑을 때의 키와 마지막 시각. 꺼낼 때 그 키의 기록이 그대로인지 다시 본다. */
    private record Candidate(String key, Instant touchedAt) {
    }

    /** 기록 종류 하나의 표와, 가득 찼을 때 지울 후보(위 클래스 설명). */
    private final class Table<T extends Entry> {

        final Map<String, T> map = new ConcurrentHashMap<>();
        private final ArrayDeque<Candidate> candidates = new ArrayDeque<>();
        /** 훑을 때 제한 중이던 기록 중 가장 이른 만료 시각. 이 시각이 지나면 만료된 기록이 생겼으니 다시 훑는다. */
        private Instant nextLockedExpiry = Instant.MAX;
        /**
         * 지난번 훑은 뒤에도 표가 가득 찼고 남은 기록이 모두 제한 중이었는가. 그 제한이 끝나기(nextLockedExpiry) 전에는 다시 훑지 않는다.
         * 훑어서 자리가 났으면 켜지 않는다 — 그 자리에 들어온 새 키는 제한 중이 아니고 후보에도 없으므로, 다음 새 키 때 다시 훑어 찾아야 한다
         * (chagok-backend#215 PM 리뷰 1).
         */
        private boolean allLocked;
        int scans;

        /** 새 키를 넣을 자리를 만든다. 만료 → 제한 중이 아닌 가장 오래된 것 순으로 지우고, 지울 것이 없으면 false. */
        synchronized boolean makeRoom(Instant now) {
            if (map.size() < maxEntries) {
                return true;
            }
            boolean scanned = false;
            if (!now.isBefore(nextLockedExpiry)) {
                scan(now);
                scanned = true;
                if (map.size() < maxEntries) {
                    return true;
                }
            }
            while (true) {
                Candidate candidate = candidates.pollFirst();
                if (candidate == null) {
                    // 방금 훑었거나, 지난번에 모두 제한 중이었고 그 제한이 아직 하나도 끝나지 않았으면 지울 것이 없다(제한 중인 기록은 바뀌지 않음)
                    if (scanned || allLocked) {
                        return false;
                    }
                    scan(now);
                    scanned = true;
                    if (map.size() < maxEntries) {
                        return true;
                    }
                    continue;
                }
                T current = map.get(candidate.key());
                if (current == null) {
                    if (map.size() < maxEntries) {
                        return true;
                    }
                    continue;
                }
                // LIMIT: 훑은 뒤 제한 중이 되어 여기서 건너뛴 기록의 만료 시각은 nextLockedExpiry에 들어가지 않는다. 그 기록이 만료돼도 남은 후보를
                // 다 쓸 때까지는 다시 훑지 않으므로, 그동안은 「만료된 것 먼저」가 아니라 「제한 아닌 가장 오래된 후보」를 지운다(08 0.1 ④와의 작은 차이,
                // 제한 중인 기록을 만료 전에 지우지 않는다는 규칙은 그대로 — chagok-backend#215 PM 1차 리뷰 보강 2)
                if (current.touchedAt().equals(candidate.touchedAt()) && !current.locked(now) && map.remove(candidate.key(), current)) {
                    return true;
                }
            }
        }

        /** 표 전체를 한 번 훑는다: 만료된 기록을 지우고, 제한 중이 아닌 기록을 오래된 순으로 후보에 세운다. */
        private void scan(Instant now) {
            scans++;
            map.values().removeIf(entry -> entry.expired(now));
            candidates.clear();
            Instant earliestLocked = Instant.MAX;
            List<Candidate> open = new ArrayList<>();
            for (Map.Entry<String, T> e : map.entrySet()) {
                T entry = e.getValue();
                if (entry.locked(now)) {
                    earliestLocked = entry.expiresAt().isBefore(earliestLocked) ? entry.expiresAt() : earliestLocked;
                } else {
                    open.add(new Candidate(e.getKey(), entry.touchedAt()));
                }
            }
            open.sort(Comparator.comparing(Candidate::touchedAt));
            candidates.addAll(open);
            nextLockedExpiry = earliestLocked;
            allLocked = open.isEmpty() && map.size() >= maxEntries;
        }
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

        Instant expiresAt();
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

        @Override
        public Instant expiresAt() {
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
