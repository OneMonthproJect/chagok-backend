package com.wanted.chagok.global.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ShopResponseCacheTest {

    private final AtomicLong nanos = new AtomicLong();
    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-07T01:00:00Z"));
    private final ShopResponseCache cache = new ShopResponseCache(60, 10, clock, nanos::get);

    private static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void set(Instant value) {
            this.now = value;
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("Asia/Seoul");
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

    private String load(long shop, String name, String args, AtomicInteger calls) {
        return cache.get(shop, name, args, () -> name + calls.incrementAndGet());
    }

    @Test
    @DisplayName("같은 정비소·같은 요청은 TTL 안에서 한 번만 계산하고 같은 값을 준다")
    void hit() {
        AtomicInteger calls = new AtomicInteger();
        assertThat(load(1, "briefing", "", calls)).isEqualTo("briefing1");
        assertThat(load(1, "briefing", "", calls)).isEqualTo("briefing1");
        assertThat(calls).hasValue(1);
    }

    @Test
    @DisplayName("정비소가 다르면 서로의 값을 보지 못한다(격리, I-3)")
    void shopsAreIsolated() {
        AtomicInteger calls = new AtomicInteger();
        assertThat(load(1, "report", "a", calls)).isEqualTo("report1");
        assertThat(load(2, "report", "a", calls)).isEqualTo("report2");
        assertThat(load(1, "report", "a", calls)).isEqualTo("report1");
        assertThat(calls).hasValue(2);
    }

    @Test
    @DisplayName("이름·인자가 다르면 따로 저장한다")
    void keyIncludesNameAndArgs() {
        AtomicInteger calls = new AtomicInteger();
        load(1, "report", "2026-01-01|2026-01-31", calls);
        load(1, "report", "2026-02-01|2026-02-28", calls);
        load(1, "targets", "", calls);
        assertThat(calls).hasValue(3);
    }

    @Test
    @DisplayName("TTL이 지나면 다시 계산한다")
    void expires() {
        AtomicInteger calls = new AtomicInteger();
        load(1, "briefing", "", calls);
        nanos.addAndGet(59_000_000_000L);
        load(1, "briefing", "", calls);
        assertThat(calls).hasValue(1);
        nanos.addAndGet(2_000_000_000L);
        load(1, "briefing", "", calls);
        assertThat(calls).hasValue(2);
    }

    @Test
    @DisplayName("서울 날짜가 바뀌면 새로 계산한다")
    void dayChange() {
        AtomicInteger calls = new AtomicInteger();
        load(1, "briefing", "", calls);
        clock.set(Instant.parse("2026-12-07T15:00:01Z")); // 서울 12-08 00:00:01
        load(1, "briefing", "", calls);
        assertThat(calls).hasValue(2);
    }

    @Test
    @DisplayName("evict는 그 정비소만 비운다")
    void evictOneShop() {
        AtomicInteger calls = new AtomicInteger();
        load(1, "briefing", "", calls);
        load(2, "briefing", "", calls);
        cache.evict(1);
        load(1, "briefing", "", calls);
        load(2, "briefing", "", calls);
        assertThat(calls).hasValue(3);
    }

    @Test
    @DisplayName("evictAll은 모든 정비소를 비운다")
    void evictAll() {
        AtomicInteger calls = new AtomicInteger();
        load(1, "briefing", "", calls);
        load(2, "briefing", "", calls);
        cache.evictAll();
        load(1, "briefing", "", calls);
        load(2, "briefing", "", calls);
        assertThat(calls).hasValue(4);
    }

    @Test
    @DisplayName("계산 중에 그 정비소에 쓰기가 끝났으면 그 결과는 저장하지 않는다")
    void staleResultIsNotStored() {
        AtomicInteger calls = new AtomicInteger();
        String first = cache.get(1, "briefing", "", () -> {
            cache.evict(1); // 계산하는 동안 쓰기 요청이 끝남
            return "old" + calls.incrementAndGet();
        });
        assertThat(first).isEqualTo("old1");
        assertThat(cache.get(1, "briefing", "", () -> "new" + calls.incrementAndGet())).isEqualTo("new2");
    }

    @Test
    @DisplayName("계산 중 evictAll이 있었어도 저장하지 않는다")
    void staleResultIsNotStoredAfterEvictAll() {
        String first = cache.get(1, "briefing", "", () -> {
            cache.evictAll();
            return "old";
        });
        assertThat(first).isEqualTo("old");
        assertThat(cache.get(1, "briefing", "", () -> "new")).isEqualTo("new");
    }

    @Test
    @DisplayName("계산이 예외로 끝나면 저장하지 않고 예외를 그대로 낸다")
    void exceptionIsNotCached() {
        assertThatThrownBy(() -> cache.get(1, "report", "x", () -> {
            throw new IllegalStateException("boom");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(cache.get(1, "report", "x", () -> "ok")).isEqualTo("ok");
    }

    @Test
    @DisplayName("TTL 0이면 캐시를 끈다")
    void disabled() {
        ShopResponseCache off = new ShopResponseCache(0, 10, clock, nanos::get);
        AtomicInteger calls = new AtomicInteger();
        off.get(1, "briefing", "", calls::incrementAndGet);
        off.get(1, "briefing", "", calls::incrementAndGet);
        assertThat(calls).hasValue(2);
    }

    @Test
    @DisplayName("항목 수가 상한에 닿으면 만료된 것부터, 그래도 넘으면 모두 비운다")
    void maxEntries() {
        ShopResponseCache small = new ShopResponseCache(60, 2, clock, nanos::get);
        AtomicInteger calls = new AtomicInteger();
        small.get(1, "a", "", calls::incrementAndGet);
        small.get(1, "b", "", calls::incrementAndGet);
        small.get(1, "c", "", calls::incrementAndGet); // 상한 → 모두 비우고 c만 저장
        assertThat(calls).hasValue(3);
        small.get(1, "c", "", calls::incrementAndGet);
        assertThat(calls).hasValue(3);
        small.get(1, "a", "", calls::incrementAndGet);
        assertThat(calls).hasValue(4);
    }

    @Test
    @DisplayName("한 정비소가 칸을 다 써도 다른 정비소의 캐시는 남는다 — 58의 from을 바꿔 201번 부르는 정비소 A가 B의 14·57을 밀어내지 않는다 (#278)")
    void oneShopCannotEvictOthers() {
        ShopResponseCache c = new ShopResponseCache(60, 200, 50, clock, nanos::get);
        AtomicInteger bCalls = new AtomicInteger();
        c.get(2, "briefing", "", bCalls::incrementAndGet);
        c.get(2, "report", "x", bCalls::incrementAndGet);
        AtomicInteger aCalls = new AtomicInteger();
        for (int i = 0; i < 201; i++) {
            c.get(1, "report", "from=" + i, aCalls::incrementAndGet);
        }
        c.get(2, "briefing", "", bCalls::incrementAndGet);
        c.get(2, "report", "x", bCalls::incrementAndGet);
        assertThat(bCalls).hasValue(2); // B는 다시 계산하지 않았다
    }

    @Test
    @DisplayName("정비소별 상한에 닿으면 만료된 것부터, 그래도 넘으면 그 정비소 항목만 비운다")
    void perShopCapClearsOnlyThatShop() {
        ShopResponseCache c = new ShopResponseCache(60, 100, 2, clock, nanos::get);
        AtomicInteger calls = new AtomicInteger();
        c.get(2, "z", "", calls::incrementAndGet);
        c.get(1, "a", "", calls::incrementAndGet);
        c.get(1, "b", "", calls::incrementAndGet);
        c.get(1, "c", "", calls::incrementAndGet); // A의 상한 → A만 비우고 c 저장
        assertThat(calls).hasValue(4);
        c.get(1, "c", "", calls::incrementAndGet);
        c.get(2, "z", "", calls::incrementAndGet);
        assertThat(calls).hasValue(4);
        c.get(1, "a", "", calls::incrementAndGet);
        assertThat(calls).hasValue(5);
    }

    @Test
    @DisplayName("이미 있는 키를 다시 저장하는 것은 칸을 더 쓰지 않는다")
    void overwriteDoesNotCountAgainstShopCap() {
        ShopResponseCache c = new ShopResponseCache(60, 100, 2, clock, nanos::get);
        AtomicInteger calls = new AtomicInteger();
        c.get(1, "a", "", calls::incrementAndGet);
        c.get(1, "b", "", calls::incrementAndGet);
        nanos.addAndGet(61_000_000_000L); // 둘 다 만료 → a를 다시 계산해 저장
        c.get(1, "a", "", calls::incrementAndGet);
        c.get(1, "b", "", calls::incrementAndGet);
        assertThat(calls).hasValue(4);
        c.get(1, "a", "", calls::incrementAndGet);
        c.get(1, "b", "", calls::incrementAndGet);
        assertThat(calls).hasValue(4); // 둘 다 캐시에 있다
    }
}
