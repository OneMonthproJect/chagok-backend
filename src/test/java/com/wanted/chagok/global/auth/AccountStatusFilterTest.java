package com.wanted.chagok.global.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.json.JsonMapper;

/** 계정 상태 필터 단위 테스트 (08 0.6, X18~X21). 상태별 응답 코드와 열어 둘 API 표, DB를 읽지 않고 건너뛰는 경우를 본다. */
class AccountStatusFilterTest {

    private final AccountStatusReader reader = mock(AccountStatusReader.class);
    private final AccountStatusFilter filter =
        new AccountStatusFilter(reader, new SecurityErrorResponder(JsonMapper.builder().build()));

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private void loginAs(Object principal) {
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(principal, "n", List.of()));
    }

    private Result run(String method, String path) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request, response, chain);
        return new Result(response, chain.getRequest() != null);
    }

    private record Result(MockHttpServletResponse response, boolean passed) {
        String body() throws Exception {
            return response.getContentAsString();
        }
    }

    private void status(AccountStatus status) {
        loginAs(new LoginStaff(7, 1, StaffRole.OWNER));
        when(reader.read(7)).thenReturn(status);
    }

    @Test
    void 정상_계정은_통과한다() throws Exception {
        status(AccountStatus.OK);
        assertThat(run("GET", "/api/customers").passed()).isTrue();
    }

    @Test
    void 계정_행이_없으면_401_AUTH_REQUIRED() throws Exception {
        status(AccountStatus.NOT_FOUND);
        Result r = run("GET", "/api/customers");
        assertThat(r.passed()).isFalse();
        assertThat(r.response().getStatus()).isEqualTo(401);
        assertThat(r.body()).contains("AUTH_REQUIRED");
    }

    @Test
    void 비활성_계정은_403_ACCOUNT_INACTIVE() throws Exception {
        status(AccountStatus.INACTIVE);
        Result r = run("GET", "/api/me");
        assertThat(r.passed()).isFalse();
        assertThat(r.response().getStatus()).isEqualTo(403);
        assertThat(r.body()).contains("ACCOUNT_INACTIVE");
    }

    @Test
    void 정비소_정지는_열어_둔_API_없이_403_SHOP_SUSPENDED() throws Exception {
        status(AccountStatus.SHOP_SUSPENDED);
        for (String[] call : new String[][] {
            {"GET", "/api/me"}, {"POST", "/api/me/password"}, {"POST", "/api/me/terms-agreement"}, {"GET", "/api/customers"}}) {
            Result r = run(call[0], call[1]);
            assertThat(r.passed()).as(call[0] + " " + call[1]).isFalse();
            assertThat(r.response().getStatus()).isEqualTo(403);
            assertThat(r.body()).contains("SHOP_SUSPENDED");
        }
    }

    @Test
    void 임시_비밀번호_상태는_me와_비밀번호_변경만_연다() throws Exception {
        status(AccountStatus.PASSWORD_CHANGE_REQUIRED);
        assertThat(run("GET", "/api/me").passed()).isTrue();
        assertThat(run("POST", "/api/me/password").passed()).isTrue();

        Result blocked = run("GET", "/api/customers");
        assertThat(blocked.passed()).isFalse();
        assertThat(blocked.response().getStatus()).isEqualTo(403);
        assertThat(blocked.body()).contains("PASSWORD_CHANGE_REQUIRED");
        // 약관 동의도 비밀번호를 바꾸기 전에는 열리지 않는다
        assertThat(run("POST", "/api/me/terms-agreement").passed()).isFalse();
    }

    /** 앱을 컨텍스트 경로(예: /chagok) 아래에 둘 때. 개선 스터디 2회차 영역 3: 커버리지 리포트에서 이 분기(pathOf)가 한 번도 실행되지 않았다. */
    private Result runUnderContext(String method, String uri) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
        request.setContextPath("/chagok");
        request.setServletPath(uri.substring("/chagok".length()));
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request, response, chain);
        return new Result(response, chain.getRequest() != null);
    }

    @Test
    void 컨텍스트_경로가_있어도_열어_둔_API_표는_컨텍스트를_뺀_경로로_비교하고_나머지는_막는다() throws Exception {
        status(AccountStatus.PASSWORD_CHANGE_REQUIRED);
        assertThat(runUnderContext("GET", "/chagok/api/me").passed()).isTrue();
        assertThat(runUnderContext("POST", "/chagok/api/me/password").passed()).isTrue();

        Result blocked = runUnderContext("GET", "/chagok/api/customers");
        assertThat(blocked.passed()).isFalse();
        assertThat(blocked.response().getStatus()).isEqualTo(403);
        assertThat(blocked.body()).contains("PASSWORD_CHANGE_REQUIRED");
        // 끝 슬래시 변형은 열어 둔 표와 같지 않으므로 막힌다(컨텍스트가 있어도 원문 경로로 비교)
        assertThat(runUnderContext("GET", "/chagok/api/me/").passed()).isFalse();
    }

    @Test
    void 약관_동의_전_상태는_me_비밀번호_약관동의를_연다() throws Exception {
        status(AccountStatus.TERMS_AGREEMENT_REQUIRED);
        assertThat(run("GET", "/api/me").passed()).isTrue();
        assertThat(run("POST", "/api/me/password").passed()).isTrue();
        assertThat(run("POST", "/api/me/terms-agreement").passed()).isTrue();

        Result blocked = run("POST", "/api/customers");
        assertThat(blocked.passed()).isFalse();
        assertThat(blocked.response().getStatus()).isEqualTo(403);
        assertThat(blocked.body()).contains("TERMS_AGREEMENT_REQUIRED");
    }

    @Test
    void 사업장정보_미완료_상태는_me_67_68_69_70_73만_연다() throws Exception {
        status(AccountStatus.SHOP_PROFILE_REQUIRED);
        assertThat(run("GET", "/api/me").passed()).isTrue();
        assertThat(run("GET", "/api/shop/profile").passed()).isTrue();
        assertThat(run("PUT", "/api/shop/profile").passed()).isTrue();
        assertThat(run("GET", "/api/shop/business-hours").passed()).isTrue();
        assertThat(run("PUT", "/api/shop/business-hours").passed()).isTrue();
        assertThat(run("GET", "/api/shop/address-search").passed()).isTrue();

        // 임시 휴무(71·72)·비밀번호 변경(24)·약관(52)·업무 API는 완료 뒤에 (P2-E1 계약 3장 표)
        for (String[] api : new String[][] {{"POST", "/api/shop/closures"}, {"DELETE", "/api/shop/closures/2099-01-01"},
            {"POST", "/api/me/password"}, {"POST", "/api/me/terms-agreement"}, {"GET", "/api/items"}}) {
            Result blocked = run(api[0], api[1]);
            assertThat(blocked.passed()).as("%s %s", api[0], api[1]).isFalse();
            assertThat(blocked.response().getStatus()).isEqualTo(403);
            assertThat(blocked.body()).contains("SHOP_PROFILE_REQUIRED");
        }
    }

    @Test
    void 사업장정보_미완료_상태는_열어_둔_경로의_변형도_막는다() throws Exception {
        status(AccountStatus.SHOP_PROFILE_REQUIRED);
        // 정확히 같은 메서드·경로만 연다(접두·끝 슬래시·다른 메서드는 막음) — 정규화·접두 매칭이 들어오면 여기서 잡는다
        for (String[] api : new String[][] {{"GET", "/api/shop/profile/"}, {"POST", "/api/shop/profile"},
            {"DELETE", "/api/shop/business-hours"}, {"POST", "/api/shop/address-search"}, {"GET", "/api/shop/profile/extra"},
            // 필터는 디코딩 전 getRequestURI로 비교한다 — 인코딩(%70 = p) 변형도 허용 목록과 달라 막힌다(dyk816 2차 리뷰)
            {"GET", "/api/shop/%70rofile"},
            // 대소문자도 정확히 비교한다(08 X23 「대소문자」 변형, chagok-docs#353)
            {"GET", "/api/shop/Profile"}, {"PUT", "/api/Shop/business-hours"}}) {
            Result blocked = run(api[0], api[1]);
            assertThat(blocked.passed()).as("%s %s", api[0], api[1]).isFalse();
            assertThat(blocked.body()).contains("SHOP_PROFILE_REQUIRED");
        }
        assertThat(run("GET", "/api/shop/address-search").passed()).isTrue();
    }

    @Test
    void 메서드가_다르면_열어_둔_경로여도_막는다() throws Exception {
        status(AccountStatus.PASSWORD_CHANGE_REQUIRED);
        assertThat(run("POST", "/api/me").passed()).isFalse();
        assertThat(run("GET", "/api/me/password").passed()).isFalse();
    }

    @Test
    void 관리자_경로는_DB를_읽지_않고_통과한다() throws Exception {
        status(AccountStatus.INACTIVE);
        assertThat(run("POST", "/api/admin/shops/1/owner-password-reset").passed()).isTrue();
        verify(reader, never()).read(7);
    }

    @Test
    void 인증이_없는_요청은_DB를_읽지_않고_통과한다() throws Exception {
        assertThat(run("POST", "/api/auth/login").passed()).isTrue();
        verify(reader, never()).read(7);
    }

    @Test
    void 서비스_관리자_토큰은_DB를_읽지_않고_통과한다() throws Exception {
        loginAs(new LoginAdmin(3));
        assertThat(run("GET", "/api/customers").passed()).isTrue();
    }

    @Test
    void 인코딩한_api_경로도_정비소_API로_보고_확인한다() throws Exception {
        // chagok-backend#258: 적용 여부는 디코딩한 경로(Security·MVC와 같음), 허용 목록은 원문과 정확히 비교
        status(AccountStatus.INACTIVE);
        for (String path : new String[] {"/%61pi/customers", "/%61%70%69/me", "/a%70i/items"}) {
            Result r = run("GET", path);
            assertThat(r.passed()).as(path).isFalse();
            assertThat(r.body()).contains("ACCOUNT_INACTIVE");
        }
        status(AccountStatus.PASSWORD_CHANGE_REQUIRED);
        assertThat(run("GET", "/%61pi/me").passed()).as("허용 목록은 원문 비교 — 인코딩한 03은 열지 않음").isFalse();
        assertThat(run("GET", "/api/me").passed()).isTrue();
    }

    @Test
    void api_밖_경로는_건너뛴다() throws Exception {
        status(AccountStatus.INACTIVE);
        assertThat(run("GET", "/actuator/health").passed()).isTrue();
        verify(reader, never()).read(7);
    }
}
