package com.wanted.chagok.global.web;

import java.time.Clock;
import java.time.LocalDate;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * 정비소별 조회 응답 캐시 — 읽기만 하는 무거운 집계(14·30·57·58)를 짧게 들고 있어 같은 정비소의 반복 조회를 빠르게 한다.
 *
 * <p>규칙:
 * <ul>
 *   <li>키는 {@code shopId + 이름 + 인자 + 오늘 날짜(서울)}다. 정비소가 다르면 키가 달라 서로 보이지 않는다(07 I-3). 날짜가 바뀌면 새로 계산한다.</li>
 *   <li>역할·권한 검사는 이 캐시 앞(SecurityConfig)에서 끝난다. 캐시는 Controller가 권한을 통과한 뒤에만 부른다.</li>
 *   <li>값은 바뀌지 않는 응답 객체다. 예외가 나면 저장하지 않는다.</li>
 *   <li>그 정비소에 쓰기 요청({@link ShopCacheEvictionFilter})이 오면 {@link #evict}로 비운다. 계산 중에 쓰기가 끝났으면(버전이 바뀜)
 *       그 결과는 저장하지 않는다 — 옛 값이 새로 쓰이지 않게 한다.</li>
 *   <li>API를 거치지 않은 DB 직접 변경(시드 재투입 등)은 못 본다. 그 경우 최대 TTL만큼 옛 값이 보인다.</li>
 *   <li>{@code ttl-seconds}가 0 이하면 끈다(항상 새로 계산).</li>
 * </ul>
 */
public class ShopResponseCache {

    private record Key(long shopId, String name, String args, LocalDate day) {
    }

    private record Entry(Object value, long storedAtNanos) {
    }

    private final long ttlNanos;
    private final int maxEntries;
    private final Clock clock;
    private final LongSupplier ticker;
    private final ConcurrentHashMap<Key, Entry> entries = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, AtomicLong> shopVersions = new ConcurrentHashMap<>();
    private final AtomicLong globalVersion = new AtomicLong();

    public ShopResponseCache(long ttlSeconds, int maxEntries, Clock clock) {
        this(ttlSeconds, maxEntries, clock, System::nanoTime);
    }

    ShopResponseCache(long ttlSeconds, int maxEntries, Clock clock, LongSupplier ticker) {
        this.ttlNanos = ttlSeconds * 1_000_000_000L;
        this.maxEntries = Math.max(1, maxEntries);
        this.clock = clock;
        this.ticker = ticker;
    }

    /** 캐시에 있으면 그 값을, 없거나 만료면 {@code loader}로 계산해 돌려준다. */
    @SuppressWarnings("unchecked")
    public <T> T get(long shopId, String name, String args, Supplier<T> loader) {
        if (ttlNanos <= 0) {
            return loader.get();
        }
        Key key = new Key(shopId, name, args, LocalDate.now(clock));
        long now = ticker.getAsLong();
        Entry hit = entries.get(key);
        if (hit != null && now - hit.storedAtNanos() < ttlNanos) {
            return (T) hit.value();
        }
        long shopBefore = versionOf(shopId);
        long globalBefore = globalVersion.get();
        T value = loader.get();
        store(key, value, shopBefore, globalBefore);
        return value;
    }

    /** 그 정비소의 캐시를 모두 비운다(그 정비소에 쓰기가 있을 때). */
    public void evict(long shopId) {
        shopVersions.computeIfAbsent(shopId, id -> new AtomicLong()).incrementAndGet();
        entries.keySet().removeIf(key -> key.shopId() == shopId);
    }

    /** 모든 정비소의 캐시를 비운다(정비소가 없는 서비스 관리자의 쓰기). */
    public void evictAll() {
        globalVersion.incrementAndGet();
        entries.clear();
    }

    private long versionOf(long shopId) {
        AtomicLong version = shopVersions.get(shopId);
        return version == null ? 0 : version.get();
    }

    /**
     * 저장 직전에 버전을 한 번 더 확인한다 — 같은 키의 칸을 잠근 {@code compute} 안에서 한다. {@link #evict}는 버전을 올린 뒤
     * {@code removeIf}(같은 칸 잠금)로 지우므로, 이 확인과 저장 사이에 evict가 끼어들어도 저장된 옛 값은 곧바로 지워진다.
     */
    private void store(Key key, Object value, long shopBefore, long globalBefore) {
        if (value == null) {
            return;
        }
        long now = ticker.getAsLong();
        if (entries.size() >= maxEntries) {
            entries.values().removeIf(entry -> now - entry.storedAtNanos() >= ttlNanos);
            if (entries.size() >= maxEntries) {
                entries.clear();
            }
        }
        entries.compute(key, (k, old) ->
            versionOf(k.shopId()) == shopBefore && globalVersion.get() == globalBefore ? new Entry(value, now) : old);
    }
}
