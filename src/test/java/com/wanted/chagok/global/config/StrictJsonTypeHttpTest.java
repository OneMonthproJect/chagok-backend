package com.wanted.chagok.global.config;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wanted.chagok.domain.account.controller.AuthController;
import com.wanted.chagok.domain.account.dto.LoginRequest;
import com.wanted.chagok.domain.account.dto.LoginResponse;
import com.wanted.chagok.domain.account.dto.MeResponse;
import com.wanted.chagok.domain.account.service.AuthService;
import com.wanted.chagok.domain.contact.controller.ContactController;
import com.wanted.chagok.domain.contact.dto.ContactCreateRequest;
import com.wanted.chagok.domain.contact.dto.ContactCreateResponse;
import com.wanted.chagok.domain.contact.service.ContactService;
import com.wanted.chagok.domain.customer.controller.CustomerController;
import com.wanted.chagok.domain.customer.dto.CustomerUpdateRequest;
import com.wanted.chagok.domain.customer.dto.CustomerUpdateResponse;
import com.wanted.chagok.domain.customer.service.CustomerService;
import com.wanted.chagok.global.auth.StaffRole;
import com.wanted.chagok.global.auth.TestAccountStatusConfig;
import com.wanted.chagok.global.auth.TestJwts;
import com.wanted.chagok.global.error.GlobalExceptionHandler;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * 요청 본문 타입 불일치 → 400 {@code INVALID_INPUT} + fieldErrors 빈 배열 (08 0.2 「본문을 읽을 수 없음」·0.3 「타입 불일치」,
 * chagok-backend#312 API-1). 실제 보안 규칙·{@link JacksonConfig}·전역 처리기를 거친다. Service는 목(DB 없음).
 * 대표 API: 01 로그인(문자열 칸에 숫자), 22 고객 수정(정수·불리언 칸에 문자열), 29 연락 기록(열거형 칸에 숫자).
 * 설정 자체의 변환 규칙 전부는 {@link JacksonConfigTest}.
 */
@WebMvcTest({AuthController.class, CustomerController.class, ContactController.class})
@Import({SecurityConfig.class, TestAccountStatusConfig.class, ClockConfig.class, JacksonConfig.class, GlobalExceptionHandler.class})
@TestPropertySource(properties = "chagok.jwt.secret=" + StrictJsonTypeHttpTest.SECRET)
class StrictJsonTypeHttpTest {

    static final String SECRET = "test-secret-test-secret-test-secret-0123456789";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private AuthService authService;

    @MockitoBean
    private CustomerService customerService;

    @MockitoBean
    private ContactService contactService;

    private static String token() {
        return "Bearer " + TestJwts.sign(SECRET, TestJwts.staff(7, 1, "OWNER", Instant.now().plusSeconds(3_600)));
    }

    private ResultActions send(MockHttpServletRequestBuilder request, String body) throws Exception {
        return mvc.perform(request.contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions login(String body) throws Exception {
        return send(post("/api/auth/login"), body);
    }

    private ResultActions updateCustomer(String body) throws Exception {
        return send(patch("/api/customers/1").header("Authorization", token()), body);
    }

    private ResultActions recordContact(String body) throws Exception {
        return send(post("/api/contacts").header("Authorization", token()), body);
    }

    /** 08 0.2: 본문을 읽을 수 없으면 400 INVALID_INPUT이고 어느 필드인지 알리지 않는다(fieldErrors 빈 배열, details null). */
    private static void expectUnreadableBody(ResultActions result) throws Exception {
        result.andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.success").value(false))
            .andExpect(jsonPath("$.data").isEmpty())
            .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
            .andExpect(jsonPath("$.error.fieldErrors").isArray())
            .andExpect(jsonPath("$.error.fieldErrors").isEmpty())
            .andExpect(jsonPath("$.error.details").isEmpty());
    }

    @Test
    @DisplayName("01: 문자열 칸(password·loginId)에 숫자·불리언 → 400 INVALID_INPUT, 로그인 처리를 부르지 않는다")
    void login_numberOrBooleanForString() throws Exception {
        expectUnreadableBody(login("{\"loginId\":\"owner_a\",\"password\":1234}"));
        expectUnreadableBody(login("{\"loginId\":12345,\"password\":\"1234\"}"));
        expectUnreadableBody(login("{\"loginId\":\"owner_a\",\"password\":true}"));
        verifyNoInteractions(authService);
    }

    @Test
    @DisplayName("01: 문자열로 보낸 정상 요청은 그대로 200 (시연 계정 1234도 문자열이면 받음)")
    void login_stringsStillOk() throws Exception {
        MeResponse staff = new MeResponse(1, "박사장", StaffRole.OWNER, 1, "차곡카센터", false, false, null, false);
        when(authService.login(eq(new LoginRequest("owner_a", "1234")), anyString()))
            .thenReturn(new LoginResponse("token-value", "Bearer", 43_200, staff));

        login("{\"loginId\":\"owner_a\",\"password\":\"1234\"}")
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.data.accessToken").value("token-value"));
    }

    @Test
    @DisplayName("22: 정수 칸 version에 숫자 문자열(\"0\"·\" 0 \"·\"\"), 불리언 칸 consent에 문자열·숫자 → 400 INVALID_INPUT, Service를 부르지 않는다")
    void customerUpdate_stringForNumberOrBoolean() throws Exception {
        expectUnreadableBody(updateCustomer("{\"version\":\"0\",\"consent\":false}"));
        expectUnreadableBody(updateCustomer("{\"version\":\" 0 \",\"consent\":false}"));
        expectUnreadableBody(updateCustomer("{\"version\":\"\",\"consent\":false}"));
        expectUnreadableBody(updateCustomer("{\"version\":0,\"consent\":\"true\"}"));
        expectUnreadableBody(updateCustomer("{\"version\":0,\"consent\":\"false\"}"));
        expectUnreadableBody(updateCustomer("{\"version\":0,\"consent\":1}"));
        expectUnreadableBody(updateCustomer("{\"version\":0,\"name\":12345}"));
        verifyNoInteractions(customerService);
    }

    @Test
    @DisplayName("22: 타입이 맞는 정상 요청은 200")
    void customerUpdate_matchingTypesOk() throws Exception {
        when(customerService.updateCustomer(eq(1L), eq(7L), eq(1L), any(CustomerUpdateRequest.class)))
            .thenReturn(new CustomerUpdateResponse(1, "김민수", "010-0000-0001", true, 1));

        updateCustomer("{\"version\":0,\"name\":\"김민수\",\"consent\":true}")
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.data.version").value(1));
    }

    @Test
    @DisplayName("29: 열거형 칸 result에 순번 숫자(1·0), 정수 칸 customerId에 숫자 문자열 → 400 INVALID_INPUT, Service를 부르지 않는다")
    void contact_numberForEnum() throws Exception {
        expectUnreadableBody(recordContact("{\"customerId\":40,\"result\":1}"));
        expectUnreadableBody(recordContact("{\"customerId\":40,\"result\":0}"));
        expectUnreadableBody(recordContact("{\"customerId\":\"40\",\"result\":\"ABSENT\"}"));
        expectUnreadableBody(recordContact("{\"customerId\":40,\"result\":\"ABSENT\",\"memo\":123}"));
        verifyNoInteractions(contactService);
    }

    @Test
    @DisplayName("29: 열거형 이름 문자열로 보낸 정상 요청은 200")
    void contact_enumNameOk() throws Exception {
        when(contactService.record(anyLong(), anyLong(), any(ContactCreateRequest.class)))
            .thenReturn(new ContactCreateResponse(15L));

        recordContact("{\"customerId\":40,\"result\":\"ABSENT\",\"memo\":\"\"}")
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.contactId").value(15));
    }
}
