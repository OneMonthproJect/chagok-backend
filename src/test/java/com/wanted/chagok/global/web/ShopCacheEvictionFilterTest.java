package com.wanted.chagok.global.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.wanted.chagok.global.auth.LoginAdmin;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.auth.StaffRole;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

class ShopCacheEvictionFilterTest {

    private final ShopResponseCache cache = new ShopResponseCache(60, 10, Clock.systemUTC());
    private final ShopCacheEvictionFilter filter = new ShopCacheEvictionFilter(cache);
    private final AtomicInteger calls = new AtomicInteger();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private void warm(long shop) {
        cache.get(shop, "briefing", "", calls::incrementAndGet);
    }

    private void login(Object principal) {
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(principal, null, List.of()));
    }

    private void run(String method) throws Exception {
        filter.doFilter(new MockHttpServletRequest(method, "/api/reservations"), new MockHttpServletResponse(), new MockFilterChain());
    }

    @Test
    @DisplayName("정비소 직원의 쓰기 요청은 그 정비소 캐시만 비운다")
    void staffWriteEvictsOwnShop() throws Exception {
        warm(1);
        warm(2);
        login(new LoginStaff(7, 1, StaffRole.OWNER));
        run("POST");
        warm(1);
        warm(2);
        assertThat(calls).hasValue(3);
    }

    @Test
    @DisplayName("PUT·PATCH·DELETE도 비운다")
    void otherWrites() throws Exception {
        login(new LoginStaff(7, 1, StaffRole.MECHANIC));
        for (String method : List.of("PUT", "PATCH", "DELETE")) {
            warm(1);
            int before = calls.get();
            run(method);
            warm(1);
            assertThat(calls.get()).as(method).isEqualTo(before + 1);
        }
    }

    @Test
    @DisplayName("읽기 요청(GET)은 비우지 않는다")
    void readDoesNotEvict() throws Exception {
        warm(1);
        login(new LoginStaff(7, 1, StaffRole.OWNER));
        run("GET");
        warm(1);
        assertThat(calls).hasValue(1);
    }

    @Test
    @DisplayName("서비스 관리자의 쓰기는 모든 정비소를 비운다")
    void adminWriteEvictsAll() throws Exception {
        warm(1);
        warm(2);
        login(new LoginAdmin(9));
        run("POST");
        warm(1);
        warm(2);
        assertThat(calls).hasValue(4);
    }

    @Test
    @DisplayName("로그인 전 요청은 캐시를 건드리지 않는다")
    void anonymousDoesNothing() throws Exception {
        warm(1);
        run("POST");
        warm(1);
        assertThat(calls).hasValue(1);
    }
}
