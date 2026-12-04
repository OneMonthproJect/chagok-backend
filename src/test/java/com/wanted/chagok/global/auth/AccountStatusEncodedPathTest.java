package com.wanted.chagok.global.auth;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wanted.chagok.domain.item.controller.ItemController;
import com.wanted.chagok.domain.item.service.ItemService;
import com.wanted.chagok.global.config.ClockConfig;
import com.wanted.chagok.global.config.JacksonConfig;
import com.wanted.chagok.global.config.SecurityConfig;
import com.wanted.chagok.global.error.GlobalExceptionHandler;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 계정 상태 확인(08 0.6)이 경로 표기와 관계없이 적용되는지 — 실제 {@code SecurityConfig}·MVC 경로 매칭을 거친다(chagok-backend#258).
 * Spring Security·MVC는 디코딩한 경로로 규칙·핸들러를 고르므로, 필터도 같은 경로로 「정비소 API인지」를 판단해야 한다. 원문 경로만 보면 인코딩한
 * 요청이 필터를 건너뛰고 컨트롤러까지 간다. 허용 목록(03·24·52)은 그대로 원문과 정확히 비교한다({@link AccountStatusFilterTest}).
 */
@WebMvcTest(ItemController.class)
@Import({SecurityConfig.class, ClockConfig.class, JacksonConfig.class, GlobalExceptionHandler.class,
    AccountStatusEncodedPathTest.StatusStub.class})
@TestPropertySource(properties = "chagok.jwt.secret=" + AccountStatusEncodedPathTest.SECRET)
class AccountStatusEncodedPathTest {

    static final String SECRET = "test-secret-test-secret-test-secret-0123456789";
    static final AtomicReference<AccountStatus> CURRENT = new AtomicReference<>(AccountStatus.OK);

    /** 이 시험에서만 상태를 바꿔 끼우는 판정 스텁(늘 OK인 {@link TestAccountStatusConfig} 대신) */
    @TestConfiguration
    static class StatusStub {
        @Bean
        AccountStatusReader accountStatusReader() {
            return staffId -> CURRENT.get();
        }
    }

    /** 인코딩 표기 — 모두 디코딩하면 {@code /api/items}(13) */
    private static final List<String> ENCODED = List.of("/%61pi/items", "/%61%70%69/items", "/a%70i/items", "/api/%69tems");

    private static final Map<AccountStatus, String> BLOCKED = Map.of(
        AccountStatus.INACTIVE, "ACCOUNT_INACTIVE",
        AccountStatus.SHOP_SUSPENDED, "SHOP_SUSPENDED",
        AccountStatus.PASSWORD_CHANGE_REQUIRED, "PASSWORD_CHANGE_REQUIRED",
        AccountStatus.TERMS_AGREEMENT_REQUIRED, "TERMS_AGREEMENT_REQUIRED");

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private ItemService itemService;

    @AfterEach
    void reset() {
        CURRENT.set(AccountStatus.OK);
    }

    private static String ownerToken() {
        return "Bearer " + TestJwts.sign(SECRET, TestJwts.staff(7, 1, "OWNER", Instant.now().plusSeconds(3_600)));
    }

    @Test
    @DisplayName("막힌 상태(비활성·정지·임시 비밀번호·약관 전)는 경로를 인코딩해도 같은 403 상태 코드 — 컨트롤러까지 가지 않음")
    void encodedPathIsStillChecked() throws Exception {
        when(itemService.listItems(1L)).thenReturn(List.of());
        for (Map.Entry<AccountStatus, String> blocked : BLOCKED.entrySet()) {
            CURRENT.set(blocked.getKey());
            mvc.perform(get("/api/items").header("Authorization", ownerToken()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value(blocked.getValue()));
            for (String path : ENCODED) {
                mvc.perform(get(URI.create(path)).header("Authorization", ownerToken()))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error.code").value(blocked.getValue()));
            }
        }
    }

    @Test
    @DisplayName("정상 계정은 인코딩한 경로도 그대로 200 — 판단 기준만 바뀌고 통과 동작은 같음")
    void okAccountStillPasses() throws Exception {
        when(itemService.listItems(1L)).thenReturn(List.of());
        for (String path : ENCODED) {
            mvc.perform(get(URI.create(path)).header("Authorization", ownerToken())).andExpect(status().isOk());
        }
    }

    @Test
    @DisplayName("허용 목록은 원문과 정확히 비교 — 임시 비밀번호 상태에서 인코딩한 03은 열리지 않음")
    void allowListStaysExact() throws Exception {
        CURRENT.set(AccountStatus.PASSWORD_CHANGE_REQUIRED);
        mvc.perform(get(URI.create("/%61pi/me")).header("Authorization", ownerToken()))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error.code").value("PASSWORD_CHANGE_REQUIRED"));
    }
}
