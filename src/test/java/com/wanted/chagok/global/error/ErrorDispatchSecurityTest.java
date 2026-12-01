package com.wanted.chagok.global.error;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wanted.chagok.global.config.ClockConfig;
import com.wanted.chagok.global.config.JacksonConfig;
import com.wanted.chagok.global.auth.TestAccountStatusConfig;
import com.wanted.chagok.global.config.SecurityConfig;
import com.wanted.chagok.screen.visit.controller.CustomerListController;
import com.wanted.chagok.screen.visit.service.CustomerListService;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.RequestDispatcher;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * #17 후속 (형상관리 사후 리뷰): {@code SecurityConfig}의 ERROR 디스패치 허용이 <b>경로 {@code /error}일 때만</b>인지,
 * {@link ErrorDispatchController}가 5xx·상태 속성 없음·431을 08 0.2·0.3대로 감싸는지 고정한다. RANDOM_PORT 테스트
 * ({@code ErrorDispatchDbTest})는 REQUEST 디스패치만 만들 수 있어 경로 조건을 빼도 실패하지 않았다. 여기서는 MockMvc 요청의
 * 디스패치 종류를 ERROR로 바꿔 보안 필터를 직접 지나가게 한다.
 */
@WebMvcTest({ErrorDispatchController.class, CustomerListController.class})
@Import({SecurityConfig.class, TestAccountStatusConfig.class, ClockConfig.class, JacksonConfig.class, GlobalExceptionHandler.class})
@TestPropertySource(properties = "chagok.jwt.secret=test-secret-test-secret-test-secret-0123456789")
class ErrorDispatchSecurityTest {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private CustomerListService customerListService;

    /** 컨테이너가 오류를 넘길 때처럼 ERROR 디스패치와 원래 상태 코드를 붙인다. */
    private static RequestPostProcessor errorDispatch(Integer originalStatus) {
        return request -> {
            request.setDispatcherType(DispatcherType.ERROR);
            if (originalStatus != null) {
                request.setAttribute(RequestDispatcher.ERROR_STATUS_CODE, originalStatus);
            }
            return request;
        };
    }

    @Test
    @DisplayName("ERROR 디스패치라도 경로가 /error가 아니면(/api/customers) 허용하지 않는다 → 토큰 없음 401, 컨트롤러에 닿지 않음 (경로 조건)")
    void errorDispatchToOtherPathIsNotPermitted() throws Exception {
        mvc.perform(get("/api/customers").with(errorDispatch(400)))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.error.code").value("AUTH_REQUIRED"));
        verifyNoInteractions(customerListService);
    }

    @Test
    @DisplayName("ERROR 디스패치 + /error는 토큰 없이 지나가 원래 상태(400)를 공통 응답으로 (허용 범위의 정상 경로)")
    void errorDispatchToErrorPathIsPermitted() throws Exception {
        mvc.perform(get("/error").with(errorDispatch(400)))
            .andExpect(status().isBadRequest())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.success").value(false))
            .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
            .andExpect(jsonPath("$.error.fieldErrors").isEmpty());
    }

    @Test
    @DisplayName("5xx는 500 INTERNAL_ERROR, 본문에 예외 메시지가 없다 (08 0.3 내부 정보 미노출)")
    void serverErrorIsWrapped() throws Exception {
        mvc.perform(get("/error").with(errorDispatch(503)).with(request -> {
                request.setAttribute(RequestDispatcher.ERROR_EXCEPTION, new IllegalStateException("db password=secret"));
                return request;
            }))
            .andExpect(status().isInternalServerError())
            .andExpect(jsonPath("$.error.code").value("INTERNAL_ERROR"))
            .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("secret"))));
    }

    @Test
    @DisplayName("상태 속성이 없으면 500 INTERNAL_ERROR")
    void missingStatusIsInternalError() throws Exception {
        mvc.perform(get("/error").with(errorDispatch(null)))
            .andExpect(status().isInternalServerError())
            .andExpect(jsonPath("$.error.code").value("INTERNAL_ERROR"));
    }

    @Test
    @DisplayName("컨테이너가 431(헤더가 너무 큼)을 /error로 넘긴 경우의 감싸기 규칙: 그 밖 4xx라 400 INVALID_INPUT (08 0.3). Tomcat이 431을 /error로 넘기는지는 이 테스트 범위 밖")
    void headerTooLargeIsInvalidInput() throws Exception {
        mvc.perform(get("/error").with(errorDispatch(431)))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"));
    }
}
