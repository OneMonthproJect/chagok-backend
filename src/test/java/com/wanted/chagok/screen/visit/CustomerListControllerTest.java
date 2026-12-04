package com.wanted.chagok.screen.visit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wanted.chagok.global.auth.TestJwts;
import com.wanted.chagok.global.config.ClockConfig;
import com.wanted.chagok.global.config.JacksonConfig;
import com.wanted.chagok.global.auth.TestAccountStatusConfig;
import com.wanted.chagok.global.config.SecurityConfig;
import com.wanted.chagok.global.error.GlobalExceptionHandler;
import com.wanted.chagok.global.web.PageLimit;
import com.wanted.chagok.global.web.SortSpec;
import com.wanted.chagok.screen.visit.controller.CustomerListController;
import com.wanted.chagok.screen.visit.dto.CustomerListResponse;
import com.wanted.chagok.screen.visit.service.CustomerListService;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * API 05 (08 05): P1부터 {@code screen/visit}이 받는다(D-80). 실제 보안 규칙·검증·전역 처리기를 거친 요청/응답 모양이고 Service는 목이다.
 * 검색·격리(X1·X2)의 저장 정합성은 {@code CustomerServiceDbTest}, 지표 계산은 {@code CustomerMetricsTest}·{@code CustomerMetricsSeedHttpDbTest}.
 * (P0의 {@code CustomerControllerTest} 05 테스트를 옮겨 왔다.)
 */
@WebMvcTest(CustomerListController.class)
@Import({SecurityConfig.class, TestAccountStatusConfig.class, ClockConfig.class, JacksonConfig.class, GlobalExceptionHandler.class})
@TestPropertySource(properties = "chagok.jwt.secret=" + CustomerListControllerTest.SECRET)
class CustomerListControllerTest {

    static final String SECRET = "test-secret-test-secret-test-secret-0123456789";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private CustomerListService service;

    private String token(long shopId, String role) {
        return "Bearer " + TestJwts.sign(SECRET, TestJwts.staff(7, shopId, role, Instant.now().plusSeconds(3_600)));
    }

    private static CustomerListResponse empty(int size) {
        return new CustomerListResponse(List.of(), 0, size, 0, 0, 0);
    }

    @Test
    @DisplayName("05: 토큰의 shopId로 조회하고 08 모양(마스킹한 phone, 고객 지표 lastVisitDate·visitCount·hasUpcomingCheck)으로 응답")
    void search_usesTokenShopAndReturnsSpecShape() throws Exception {
        when(service.search(eq(1L), eq("0001"), any(PageLimit.class), eq(false), any(SortSpec.class))).thenReturn(new CustomerListResponse(
            List.of(
                new CustomerListResponse.Item(1, "김민수", "010-****-0001", true,
                    List.of(new CustomerListResponse.VehicleItem(1, "12가0001")), LocalDate.of(2026, 5, 20), 2, true, com.wanted.chagok.domain.customer.api.CustomerStatus.ACTIVE),
                new CustomerListResponse.Item(5, "정우성", "010-****-0005", false, List.of(), null, 0, false, com.wanted.chagok.domain.customer.api.CustomerStatus.ACTIVE)),
            0, 20, 2, 1, 2));

        mvc.perform(get("/api/customers").param("q", "0001").header("Authorization", token(1, "MECHANIC")))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.error").isEmpty())
            .andExpect(jsonPath("$.data.items[0].customerId").value(1))
            .andExpect(jsonPath("$.data.items[0].phone").value("010-****-0001"))
            .andExpect(jsonPath("$.data.items[0].consent").value(true))
            .andExpect(jsonPath("$.data.items[0].vehicles[0].plateNumber").value("12가0001"))
            .andExpect(jsonPath("$.data.items[0].lastVisitDate").value("2026-05-20"))
            .andExpect(jsonPath("$.data.items[0].visitCount").value(2))
            .andExpect(jsonPath("$.data.items[0].hasUpcomingCheck").value(true))
            // 방문 0회·차량 없음: null·0·false (08 05)
            .andExpect(jsonPath("$.data.items[1].lastVisitDate").isEmpty())
            .andExpect(jsonPath("$.data.items[1].visitCount").value(0))
            .andExpect(jsonPath("$.data.items[1].hasUpcomingCheck").value(false))
            .andExpect(jsonPath("$.data.items[1].vehicles").isEmpty())
            .andExpect(jsonPath("$.data.page").value(0))
            .andExpect(jsonPath("$.data.size").value(20))
            .andExpect(jsonPath("$.data.totalElements").value(2))
            .andExpect(jsonPath("$.data.totalPages").value(1));
    }

    @Test
    @DisplayName("X8 요청 쿼리의 shopId=2는 무시하고 토큰의 shopId(1)로 처리")
    void x8_queryShopIdIsIgnored() throws Exception {
        when(service.search(anyLong(), any(), any(PageLimit.class), eq(false), any(SortSpec.class))).thenReturn(empty(20));

        mvc.perform(get("/api/customers").param("shopId", "2").header("Authorization", token(1, "OWNER")))
            .andExpect(status().isOk());

        verify(service).search(eq(1L), any(), any(PageLimit.class), eq(false), any(SortSpec.class));
    }

    @Test
    @DisplayName("K3 includeInactive=true를 서비스에 넘기고, 응답 항목에 status가 실린다 (기본은 false)")
    void search_includeInactive() throws Exception {
        when(service.search(anyLong(), any(), any(PageLimit.class), eq(true), any(SortSpec.class))).thenReturn(new CustomerListResponse(
            List.of(new CustomerListResponse.Item(7, "이영희", "010-****-0007", false, List.of(), null, 0, false,
                com.wanted.chagok.domain.customer.api.CustomerStatus.INACTIVE)), 0, 20, 1, 1, 1));

        mvc.perform(get("/api/customers").param("includeInactive", "true").header("Authorization", token(1, "OWNER")))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items[0].status").value("INACTIVE"));

        verify(service).search(eq(1L), any(), any(PageLimit.class), eq(true), any(SortSpec.class));
    }

    @Test
    @DisplayName("includeInactive가 불리언이 아니면(abc) 400 INVALID_INPUT")
    void search_includeInactive_badValue() throws Exception {
        mvc.perform(get("/api/customers").param("includeInactive", "abc").header("Authorization", token(1, "OWNER")))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"));
    }

    @Test
    @DisplayName("쪽 크기는 최대 50으로 자른다 (size=999 → 50)")
    void search_sizeIsCappedAt50() throws Exception {
        when(service.search(anyLong(), any(), any(PageLimit.class), eq(false), any(SortSpec.class))).thenReturn(empty(50));

        mvc.perform(get("/api/customers").param("size", "999").header("Authorization", token(1, "OWNER")))
            .andExpect(status().isOk());

        ArgumentCaptor<PageLimit> limit = ArgumentCaptor.forClass(PageLimit.class);
        verify(service).search(eq(1L), any(), limit.capture(), eq(false), any(SortSpec.class));
        assertThat(limit.getValue()).isEqualTo(new PageLimit(0, 50));
    }

    @Test
    @DisplayName("P2-E5 sort: 허용 필드·방향은 서비스로 넘기고, 그 밖은 400 INVALID_INPUT(field sort)이며 서비스를 부르지 않는다")
    void search_sort() throws Exception {
        when(service.search(anyLong(), any(), any(PageLimit.class), eq(false), any(SortSpec.class))).thenReturn(empty(20));
        mvc.perform(get("/api/customers").param("sort", "lastVisitDate,asc").header("Authorization", token(1, "OWNER")))
            .andExpect(status().isOk());
        verify(service).search(eq(1L), any(), any(PageLimit.class), eq(false),
            eq(new SortSpec("lastVisitDate", SortSpec.Direction.ASC)));

        for (String bad : new String[] {"phone", "name,up", "id"}) {
            mvc.perform(get("/api/customers").param("sort", bad).header("Authorization", token(1, "OWNER")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("sort"));
        }
        verify(service, times(1)).search(anyLong(), any(), any(PageLimit.class), eq(false), any(SortSpec.class));
    }

    @Test
    @DisplayName("쪽 번호 음수·숫자 아닌 size → 400 INVALID_INPUT")
    void search_badPaging() throws Exception {
        mvc.perform(get("/api/customers").param("page", "-1").header("Authorization", token(1, "OWNER")))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("page"));
        mvc.perform(get("/api/customers").param("size", "abc").header("Authorization", token(1, "OWNER")))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"));
    }

    @Test
    @DisplayName("검색어 q는 50자까지, 51자는 400 INVALID_INPUT + fieldErrors q이고 service를 부르지 않음 (D-84, 08 0.1 입력 상한)")
    void search_queryLengthLimit() throws Exception {
        when(service.search(anyLong(), any(), any(PageLimit.class), eq(false), any(SortSpec.class))).thenReturn(empty(20));

        mvc.perform(get("/api/customers").param("q", "가".repeat(50)).header("Authorization", token(1, "OWNER")))
            .andExpect(status().isOk());
        mvc.perform(get("/api/customers").param("q", "가".repeat(51)).header("Authorization", token(1, "OWNER")))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("q"));

        verify(service, times(1)).search(anyLong(), any(), any(PageLimit.class), eq(false), any(SortSpec.class));
    }

    @Test
    @DisplayName("토큰 없음 401, 서비스 관리자 토큰 403 (X9·X10)")
    void search_authRules() throws Exception {
        mvc.perform(get("/api/customers")).andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.error.code").value("AUTH_REQUIRED"));
        String admin = "Bearer " + TestJwts.sign(SECRET, TestJwts.admin(1, Instant.now().plusSeconds(3_600)));
        mvc.perform(get("/api/customers").header("Authorization", admin)).andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
    }
}
