package com.wanted.chagok.global.web;

import com.wanted.chagok.global.auth.LoginAdmin;
import com.wanted.chagok.global.auth.LoginStaff;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 로그인한 사용자의 쓰기 요청({@code POST·PUT·PATCH·DELETE})이 오면 {@link ShopResponseCache}를 비운다 — 요청을 처리하기 전과 뒤 두 번.
 * 처리 중에 그 정비소 값을 읽어 간 요청이 옛 값을 새로 저장하지 못하게 하려는 것이다. 성공·실패를 가리지 않고(실패한 쓰기는 비워도 손해가 없다)
 * 어떤 화면에 영향이 있는지 따지지 않고 그 정비소 전체를 비운다.
 *
 * <p>Spring Security 필터 체인 <b>뒤</b>에서 돈다(인증된 사용자를 알고, 권한이 없어 막힌 요청은 여기까지 오지 않는다).
 * 정비사·사장은 자기 정비소만, 서비스 관리자는 정비소가 없어 전체를 비운다. 로그인 전 요청은 건드리지 않는다.
 */
public class ShopCacheEvictionFilter extends OncePerRequestFilter {

    private static final Set<String> WRITES = Set.of("POST", "PUT", "PATCH", "DELETE");

    private final ShopResponseCache cache;

    public ShopCacheEvictionFilter(ShopResponseCache cache) {
        this.cache = cache;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !WRITES.contains(request.getMethod());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
        throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        Object principal = authentication == null ? null : authentication.getPrincipal();
        if (principal instanceof LoginStaff staff) {
            cache.evict(staff.shopId());
            try {
                chain.doFilter(request, response);
            } finally {
                cache.evict(staff.shopId());
            }
        } else if (principal instanceof LoginAdmin) {
            cache.evictAll();
            try {
                chain.doFilter(request, response);
            } finally {
                cache.evictAll();
            }
        } else {
            chain.doFilter(request, response);
        }
    }
}
