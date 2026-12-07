package com.wanted.chagok.global.config;

import com.wanted.chagok.global.web.ShopCacheEvictionFilter;
import com.wanted.chagok.global.web.ShopResponseCache;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/**
 * 정비소별 조회 응답 캐시(14·30·57·58)와 쓰기 요청 때 비우는 필터. 필터는 Spring Security 체인 뒤에서 돌도록 가장 늦은 쪽에 둔다.
 * {@code chagok.response-cache.ttl-seconds}(기본 60, 0 이하면 끔)·{@code max-entries}(기본 200).
 */
@Configuration
public class ResponseCacheConfig {

    @Bean
    public ShopResponseCache shopResponseCache(@Value("${chagok.response-cache.ttl-seconds:60}") long ttlSeconds,
                                               @Value("${chagok.response-cache.max-entries:200}") int maxEntries, Clock clock) {
        return new ShopResponseCache(ttlSeconds, maxEntries, clock);
    }

    @Bean
    public FilterRegistrationBean<ShopCacheEvictionFilter> shopCacheEvictionFilter(ShopResponseCache cache) {
        FilterRegistrationBean<ShopCacheEvictionFilter> registration = new FilterRegistrationBean<>(new ShopCacheEvictionFilter(cache));
        registration.addUrlPatterns("/api/*");
        registration.setOrder(Ordered.LOWEST_PRECEDENCE - 10);
        return registration;
    }
}
