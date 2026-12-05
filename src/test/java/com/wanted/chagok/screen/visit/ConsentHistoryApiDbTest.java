package com.wanted.chagok.screen.visit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.wanted.chagok.domain.customer.api.CustomerWriter;
import com.wanted.chagok.global.auth.TestJwts;
import com.wanted.chagok.global.auth.TestShopProfile;
import com.wanted.chagok.global.auth.TestTermsAgreement;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/**
 * P2-B5 동의 이력: 등록(06)·수정(22)·익명화(49)가 남기는 이력과 조회 API 66을 실제 보안 필터·DB로 본다
 * (정상·같은 값·격리 404·서비스 관리자 403·401·고객 삭제). 롤백은 트랜잭션 밖이 필요해 {@link ConsentHistoryRollbackDbTest}. 앱 전체가 뜨므로 MySQL이 필요하다({@code ./gradlew dbTest}).
 */
@Tag("db")
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ConsentHistoryApiDbTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private CustomerWriter customerWriter;

    @Value("${chagok.jwt.secret}")
    private String secret;

    private final String suffix = UUID.randomUUID().toString().substring(0, 8);
    private final Instant later = Instant.now().plusSeconds(3_600);
    private long shopA;
    private long shopB;
    private long ownerA;
    private long mechanicA;
    private long ownerB;

    @BeforeEach
    void data() {
        shopA = insertShop("가카센터" + suffix);
        shopB = insertShop("나카센터" + suffix);
        ownerA = insertStaff(shopA, "oa_" + suffix, "박사장", "OWNER");
        mechanicA = insertStaff(shopA, "ma_" + suffix, "김정비", "MECHANIC");
        ownerB = insertStaff(shopB, "ob_" + suffix, "타정비소사장", "OWNER");
        TestTermsAgreement.agreeAllOwners(jdbc);
        TestShopProfile.completeAll(jdbc);
    }

    private String token(long staffId, long shopId, String role) {
        return "Bearer " + TestJwts.sign(secret, TestJwts.staff(staffId, shopId, role, later));
    }

    private String registerBody(boolean consent) {
        return "{\"name\":\"김민수\",\"phone\":\"010-1111-2222\",\"consent\":" + consent
            + ",\"vehicle\":{\"plateNumber\":\"12가3456\",\"model\":\"아반떼\",\"modelYear\":2020,\"mileage\":1000}}";
    }

    private long register(String auth, boolean consent) throws Exception {
        String json = mvc.perform(post("/api/customers").header("Authorization", auth)
                .contentType(MediaType.APPLICATION_JSON).content(registerBody(consent)))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(json, "$.data.customerId")).longValue();
    }

    private int patchConsent(String auth, long customerId, int version, boolean consent) throws Exception {
        String json = mvc.perform(patch("/api/customers/" + customerId).header("Authorization", auth)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":" + version + ",\"consent\":" + consent + "}"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(json, "$.data.version")).intValue();
    }

    private int historyCount(long customerId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM customer_consent_history WHERE customer_id = ?", Integer.class, customerId);
    }

    @Test
    @DisplayName("등록 1행(REGISTER) → 같은 값 PATCH는 행 없음 → 바뀌면 1행(UPDATE), 최신순과 직원 이름")
    void registerThenUpdate() throws Exception {
        String owner = token(ownerA, shopA, "OWNER");
        String mechanic = token(mechanicA, shopA, "MECHANIC");
        long customerId = register(owner, true);
        assertThat(historyCount(customerId)).isEqualTo(1);

        int version = patchConsent(owner, customerId, 0, true); // 같은 값: 이력 없음(version도 그대로)
        assertThat(historyCount(customerId)).isEqualTo(1);

        version = patchConsent(mechanic, customerId, version, false); // 정비사가 철회
        assertThat(historyCount(customerId)).isEqualTo(2);
        patchConsent(owner, customerId, version, true); // 사장이 다시 동의
        assertThat(historyCount(customerId)).isEqualTo(3);

        // 사장·정비사 모두 조회할 수 있고, 같은 시각이어도 나중 행이 먼저(id 내림차순)
        for (String auth : new String[] {owner, mechanic}) {
            mvc.perform(get("/api/customers/" + customerId + "/consent-history").header("Authorization", auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(3))
                .andExpect(jsonPath("$.data[0].consent").value(true))
                .andExpect(jsonPath("$.data[0].source").value("UPDATE"))
                .andExpect(jsonPath("$.data[0].changedByStaffId").value(ownerA))
                .andExpect(jsonPath("$.data[0].changedByName").value("박사장"))
                .andExpect(jsonPath("$.data[1].consent").value(false))
                .andExpect(jsonPath("$.data[1].changedByStaffId").value(mechanicA))
                .andExpect(jsonPath("$.data[1].changedByName").value("김정비"))
                .andExpect(jsonPath("$.data[2].consent").value(true))
                .andExpect(jsonPath("$.data[2].source").value("REGISTER"));
        }
    }

    @Test
    @DisplayName("동의 안 하고 등록해도 REGISTER 1행(consent=false), 이름 변경만으로는 행이 늘지 않는다")
    void registerWithoutConsent() throws Exception {
        String owner = token(ownerA, shopA, "OWNER");
        long customerId = register(owner, false);
        mvc.perform(patch("/api/customers/" + customerId).header("Authorization", owner)
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0,\"name\":\"새이름\"}"))
            .andExpect(status().isOk());
        assertThat(historyCount(customerId)).isEqualTo(1);
        mvc.perform(get("/api/customers/" + customerId + "/consent-history").header("Authorization", owner))
            .andExpect(jsonPath("$.data.length()").value(1))
            .andExpect(jsonPath("$.data[0].consent").value(false))
            .andExpect(jsonPath("$.data[0].source").value("REGISTER"));
    }

    @Test
    @DisplayName("익명화: 동의가 켜져 있었으면 ANONYMIZE 1행(false), 꺼져 있었으면 행 없음. 익명화 뒤에도 조회된다")
    void anonymize() throws Exception {
        String owner = token(ownerA, shopA, "OWNER");
        long on = register(owner, true);
        long off = register(owner, false);

        customerWriter.lockCustomerForAnonymize(shopA, on);
        customerWriter.anonymizeCustomer(shopA, ownerA, on);
        customerWriter.lockCustomerForAnonymize(shopA, off);
        customerWriter.anonymizeCustomer(shopA, ownerA, off);

        assertThat(historyCount(on)).isEqualTo(2);
        assertThat(historyCount(off)).isEqualTo(1);
        mvc.perform(get("/api/customers/" + on + "/consent-history").header("Authorization", owner))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data[0].consent").value(false))
            .andExpect(jsonPath("$.data[0].source").value("ANONYMIZE"))
            .andExpect(jsonPath("$.data[0].changedByName").value("박사장"))
            .andExpect(jsonPath("$.data[1].source").value("REGISTER"));
    }

    @Test
    @DisplayName("격리 X25: A 토큰으로 B 고객은 404 NOT_FOUND(없는 id와 같음), 목록에 남의 이력이 섞이지 않는다")
    void otherShopCustomerIs404() throws Exception {
        long customerB = register(token(ownerB, shopB, "OWNER"), true);
        long customerA = register(token(ownerA, shopA, "OWNER"), true);

        mvc.perform(get("/api/customers/" + customerB + "/consent-history")
                .header("Authorization", token(ownerA, shopA, "OWNER")))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        mvc.perform(get("/api/customers/9999999/consent-history").header("Authorization", token(ownerA, shopA, "OWNER")))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/customers/" + customerA + "/consent-history")
                .header("Authorization", token(ownerA, shopA, "OWNER")))
            .andExpect(jsonPath("$.data.length()").value(1));
    }

    @Test
    @DisplayName("토큰 없음 → 401 AUTH_REQUIRED, 서비스 관리자 토큰 → 403 FORBIDDEN (X16 계열)")
    void anonymousAndAdminAreRejected() throws Exception {
        mvc.perform(get("/api/customers/1/consent-history"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.error.code").value("AUTH_REQUIRED"));
        mvc.perform(get("/api/customers/1/consent-history")
                .header("Authorization", "Bearer " + TestJwts.sign(secret, TestJwts.admin(1, later))))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("고객 삭제(45)는 그 고객의 이력도 함께 지운다(FK에 걸리지 않음)")
    void deleteCustomerRemovesHistory() throws Exception {
        String owner = token(ownerA, shopA, "OWNER");
        long customerId = register(owner, true);
        assertThat(historyCount(customerId)).isEqualTo(1);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/customers/" + customerId)
                .header("Authorization", owner))
            .andExpect(status().isOk());
        assertThat(historyCount(customerId)).isZero();
    }

    private long insertShop(String name) {
        jdbc.update("INSERT INTO shop (name, phone, created_at) VALUES (?, ?, ?)", name, "02-000-0000", LocalDateTime.now());
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private long insertStaff(long shop, String loginId, String name, String role) {
        jdbc.update("INSERT INTO staff (shop_id, login_id, password_hash, name, role, created_at) VALUES (?, ?, ?, ?, ?, ?)",
            shop, loginId, "x", name, role, LocalDateTime.now());
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }
}
