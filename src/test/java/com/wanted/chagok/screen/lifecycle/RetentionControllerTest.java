package com.wanted.chagok.screen.lifecycle;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wanted.chagok.global.auth.TestAccountStatusConfig;
import com.wanted.chagok.global.auth.TestJwts;
import com.wanted.chagok.global.config.ClockConfig;
import com.wanted.chagok.global.config.JacksonConfig;
import com.wanted.chagok.global.config.SecurityConfig;
import com.wanted.chagok.global.error.GlobalExceptionHandler;
import com.wanted.chagok.global.web.PageLimit;
import com.wanted.chagok.global.web.SortSpec;
import com.wanted.chagok.screen.lifecycle.controller.RetentionController;
import com.wanted.chagok.screen.lifecycle.dto.RetentionDueResponse;
import com.wanted.chagok.screen.lifecycle.service.RetentionService;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * API 48 요청 검증 (08 8.4, P2-E5). 실제 보안 규칙·검증·전역 처리기를 거치고 Service는 목이다.
 * 목록 내용·격리는 {@code RetentionServiceTest}·{@code RetentionApiDbTest}.
 */
@WebMvcTest(RetentionController.class)
@Import({SecurityConfig.class, TestAccountStatusConfig.class, ClockConfig.class, JacksonConfig.class, GlobalExceptionHandler.class})
@TestPropertySource(properties = "chagok.jwt.secret=" + RetentionControllerTest.SECRET)
class RetentionControllerTest {

    static final String SECRET = "test-secret-test-secret-test-secret-0123456789";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private RetentionService service;

    private String owner() {
        return "Bearer " + TestJwts.sign(SECRET, TestJwts.staff(1, 1, "OWNER", Instant.now().plusSeconds(3_600)));
    }

    private static RetentionDueResponse empty() {
        return new RetentionDueResponse(List.of(), 0, 20, 0, 0, 0,
            new RetentionDueResponse.Criteria(5, RetentionDueResponse.BASIS));
    }

    @Test
    @DisplayName("48 검색어 q는 50자까지, 51자는 400 INVALID_INPUT + fieldErrors q이고 service를 부르지 않음 (05 search_queryLengthLimit와 같음)")
    void list_queryLengthLimit() throws Exception {
        when(service.list(anyLong(), any(), any(PageLimit.class), any(SortSpec.class))).thenReturn(empty());

        mvc.perform(get("/api/customers/retention-due").param("q", "가".repeat(50)).header("Authorization", owner()))
            .andExpect(status().isOk());
        mvc.perform(get("/api/customers/retention-due").param("q", "가".repeat(51)).header("Authorization", owner()))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("q"));

        verify(service, times(1)).list(anyLong(), any(), any(PageLimit.class), any(SortSpec.class));
    }
}
