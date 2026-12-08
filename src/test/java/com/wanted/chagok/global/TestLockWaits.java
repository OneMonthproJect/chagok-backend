package com.wanted.chagok.global;

import java.time.Duration;
import java.util.Locale;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 동시성 DB 시험용: 다른 연결의 문장이 <b>실행 중인 채로 멈춰 있는지</b>(잠금 대기) 확인한다 (chagok-backend#312 BE3-1·BE4-6·BE5-3·BE2-1).
 * {@code Thread.sleep}으로 「기다리고 있을 것」이라고 가정하면 CI가 느릴 때 두 요청이 차례로 돌아 경합 없이 통과할 수 있다(거짓 통과).
 *
 * <p>{@code information_schema.PROCESSLIST}를 쓴다 — 같은 DB 계정의 연결은 PROCESS 권한 없이 보인다(CI의 일회용 계정도 그렇다).
 * {@code innodb_trx}·{@code performance_schema.data_lock_waits}는 PROCESS·performance_schema 권한이 필요해 CI 계정으로는 읽지 못한다.
 * 시험이 잠금을 쥐고 있는 동안 상대 문장이 실행 중으로 보이면, 그 문장은 그 잠금 앞에서 기다리는 중이다(잠금이 없으면 ms 안에 끝난다).
 */
public final class TestLockWaits {

    private static final Duration TIMEOUT = Duration.ofSeconds(20);

    private TestLockWaits() {
    }

    /**
     * 이 연결이 아닌 연결에서 {@code sqlFragment}가 든 문장이 {@code count}개 이상 실행 중이 될 때까지 기다린다. 20초 안에 안 되면 실패.
     * {@code sqlFragment}는 대소문자를 가리지 않고 {@code LIKE}의 {@code %}를 쓸 수 있다(예: {@code "insert into shop "}, {@code "from staff%for update"}).
     */
    public static void awaitBlocked(JdbcTemplate jdbc, String sqlFragment, int count) {
        long deadline = System.nanoTime() + TIMEOUT.toNanos();
        int seen = 0;
        while (System.nanoTime() < deadline) {
            seen = blocked(jdbc, sqlFragment);
            if (seen >= count) {
                return;
            }
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
        throw new AssertionError("잠금 대기에 들어간 문장이 " + count + "개가 되지 않음 (" + sqlFragment + ", 마지막 " + seen + "개) — 경합이 일어나지 않았다");
    }

    /** 지금 다른 연결에서 {@code sqlFragment}가 든 문장이 실행 중인 수. */
    public static int blocked(JdbcTemplate jdbc, String sqlFragment) {
        Integer n = jdbc.queryForObject("""
            SELECT COUNT(*) FROM information_schema.PROCESSLIST
            WHERE ID <> CONNECTION_ID() AND COMMAND = 'Query' AND LOWER(INFO) LIKE ?
            """, Integer.class, "%" + sqlFragment.toLowerCase(Locale.ROOT) + "%");
        return n == null ? 0 : n;
    }
}
