package com.wanted.chagok.global.validation;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wanted.chagok.global.auth.TestAccountFixture;
import com.wanted.chagok.global.auth.TestJwts;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/**
 * 기간 조회 30·15·42·58의 끝 날짜 경계를 실제 MySQL·보안 체인·HTTP로 확인한다 (2차 통합 안정화 D5).
 * 쿼리 끝이 {@code to + 1일 00:00}이라 {@code to = 9999-12-31}이면 DATETIME {@code 10000-01-01}을 MySQL이 거부해 500이 났다.
 * 9999-12-30은 실제 DB에서 200, 9999-12-31은 쿼리 전에 400 {@code INVALID_INPUT}({@code to})이어야 한다.
 */
@Tag("db")
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class QueryDateRangeHttpDbTest {

    private static final String[] PERIOD_APIS = {
        "/api/stats/customers", "/api/reservations", "/api/reservations/summary", "/api/insights/report"};

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Value("${chagok.jwt.secret}")
    private String secret;

    private TestAccountFixture fixture;

    @BeforeEach
    void accounts() {
        fixture = TestAccountFixture.create(jdbc);
    }

    private String ownerToken() {
        return "Bearer " + TestJwts.sign(secret,
            TestJwts.staff(fixture.ownerId(), fixture.shopId(), "OWNER", Instant.now().plusSeconds(3_600)));
    }

    @Test
    @DisplayName("D5: 30·15·42·58 — to 9999-12-30은 실제 DB에서 200, 9999-12-31은 500이 아니라 400 INVALID_INPUT(to)")
    void lastStorableDay() throws Exception {
        for (String path : PERIOD_APIS) {
            mvc.perform(get(path).param("from", "9999-12-01").param("to", "9999-12-30").header("Authorization", ownerToken()))
                .andExpect(status().isOk());
            mvc.perform(get(path).param("from", "9999-12-01").param("to", "9999-12-31").header("Authorization", ownerToken()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("to"));
            // 1000년 미만 from — MySQL은 받아서 500은 아니지만 58과 같은 규칙으로 400(15·30·42는 이번에 200 → 400)
            mvc.perform(get(path).param("from", "0999-12-31").param("to", "1000-01-01").header("Authorization", ownerToken()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("from"));
        }
    }
}
