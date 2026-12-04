package com.wanted.chagok.domain.shop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.wanted.chagok.domain.shop.entity.ShopChangeLog;
import com.wanted.chagok.domain.shop.repository.ShopChangeLogRepository;
import com.wanted.chagok.global.auth.TestShopProfile;
import com.wanted.chagok.global.auth.TestTermsAgreement;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

/**
 * P2-E1 API 67~73·03 {@code shopProfileRequired}를 실제 보안 필터·MySQL로 본다 (계약 chagok-docs#335 issuecomment-7382745373,
 * BRN 중복 chagok-docs#349). 정비소는 토큰의 {@code shopId}만 쓰고(X8, 본문 shopId 무시), 사장 외 역할은 68·70~73 403, 다른 정비소의 예약은
 * 충돌 안내에 섞이지 않는다. 사업자 상태조회는 시험 환경에 키가 없어 {@code UNAVAILABLE} → 저장 + {@code UNCHECKED} 경로다
 * (ACTIVE·휴업 등은 {@code ShopProfileServiceTest}). 앱 전체가 뜨므로 MySQL이 필요하다({@code ./gradlew dbTest}). 데이터는 롤백한다.
 */
@Tag("db")
@SpringBootTest(properties = {"chagok.public-data.juso.api-key=", "chagok.public-data.nts.service-key="})
@AutoConfigureMockMvc
@Transactional
class ShopProfileDbTest {

    private static final String TEMP = "Temp#1234";
    private static final String[] WEEK = {"MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY"};

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PasswordEncoder encoder;

    @Autowired
    private Clock clock;

    @Autowired
    private ShopChangeLogRepository changeLogRepository;

    @jakarta.persistence.PersistenceContext
    private jakarta.persistence.EntityManager em;

    private final String suffix = UUID.randomUUID().toString().substring(0, 8);
    private long shopA;
    private long shopB;
    private long ownerAId;
    private long ownerBId;
    private String ownerA;
    private String mechanicA;
    private String ownerB;

    @BeforeEach
    void data() throws Exception {
        shopA = insertShop("A정비소" + suffix);
        shopB = insertShop("B정비소" + suffix);
        ownerAId = insertStaff(shopA, "own_" + suffix, "OWNER");
        insertStaff(shopA, "mec_" + suffix, "MECHANIC");
        ownerBId = insertStaff(shopB, "ownb_" + suffix, "OWNER");
        TestTermsAgreement.agreeAllOwners(jdbc);
        ownerA = login("own_" + suffix);
        mechanicA = login("mec_" + suffix);
        ownerB = login("ownb_" + suffix);
    }

    // ---------- 67·68·03 ----------

    @Test
    @DisplayName("67 사장: 새 칼럼 NULL·빈 BRN·운영시간 없음이 누락으로 보이고(값을 지어내지 않음) today null. 정비사: 대표자·사업자 정보·누락 목록 null. 03 shopProfileRequired 사장 true·정비사 false")
    void profileBeforeInput() throws Exception {
        mvc.perform(get("/api/shop/profile").header("Authorization", ownerA))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.shopId").value(shopA))
            .andExpect(jsonPath("$.data.ownerName").doesNotExist())
            .andExpect(jsonPath("$.data.brn").value(""))
            .andExpect(jsonPath("$.data.profileCompleted").value(false))
            .andExpect(jsonPath("$.data.missingFields").value(org.hamcrest.Matchers.contains(
                "ownerName", "ownerPhone", "brn", "shopAddress", "businessHours")))
            .andExpect(jsonPath("$.data.version").value(0))
            .andExpect(jsonPath("$.data.today").isEmpty());
        mvc.perform(get("/api/shop/profile").header("Authorization", mechanicA))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.name").value("A정비소" + suffix))
            .andExpect(jsonPath("$.data.brn").isEmpty())
            .andExpect(jsonPath("$.data.shopAddress").isEmpty())
            .andExpect(jsonPath("$.data.missingFields").isEmpty());

        mvc.perform(get("/api/me").header("Authorization", ownerA))
            .andExpect(jsonPath("$.data.shopProfileRequired").value(true));
        mvc.perform(get("/api/me").header("Authorization", mechanicA))
            .andExpect(jsonPath("$.data.shopProfileRequired").value(false));
    }

    @Test
    @DisplayName("68 → 70 저장하면 완료(profileCompleted true·missingFields 빈 목록·03 false, 미완료 동안 업무 API·71은 403 SHOP_PROFILE_REQUIRED·정비사는 통과, 완료 뒤 같은 토큰 200). BRN 상태조회 실패는 저장 + UNCHECKED, 이력에 칸마다 한 행")
    void completeFlow() throws Exception {
        saveProfile(ownerA, profileBody("123-45-67890", 0, ", \"shopId\": " + shopB))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.shopId").value(shopA))
            .andExpect(jsonPath("$.data.brn").value("1234567890"))
            .andExpect(jsonPath("$.data.ownerName").value("박사장"))
            .andExpect(jsonPath("$.data.version").value(1))
            .andExpect(jsonPath("$.data.brnCheck.status").value("UNCHECKED"))
            .andExpect(jsonPath("$.data.brnCheck.checkedAt").isEmpty())
            .andExpect(jsonPath("$.data.missingFields").value(org.hamcrest.Matchers.contains("businessHours")))
            .andExpect(jsonPath("$.data.profileCompleted").value(false));
        // 본문 shopId는 무시한다(X8): B 정비소는 그대로
        assertThat(jdbc.queryForObject("SELECT owner_name FROM shop WHERE id = ?", String.class, shopB)).isNull();
        // 08 0.6 새 5번(P2-E1): 아직 운영시간이 없어 미완료 — 업무 API·임시 휴무는 막히고, 정비사는 그대로 쓴다
        mvc.perform(get("/api/items").header("Authorization", ownerA))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error.code").value("SHOP_PROFILE_REQUIRED"));
        addClosure(ownerA, "{\"date\":\"" + today().plusDays(1) + "\"}")
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error.code").value("SHOP_PROFILE_REQUIRED"));
        mvc.perform(get("/api/items").header("Authorization", mechanicA)).andExpect(status().isOk());

        saveHours(ownerA, weekBody("\"09:00\"", "\"18:00\"", "\"12:00\"", "\"13:00\"", 0))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.configured").value(true))
            .andExpect(jsonPath("$.data.weekdays.length()").value(7))
            .andExpect(jsonPath("$.data.weekdays[0].weekday").value("MONDAY"))
            .andExpect(jsonPath("$.data.weekdays[0].openTime").value("09:00"))
            .andExpect(jsonPath("$.data.weekdays[6].closed").value(true))
            .andExpect(jsonPath("$.data.weekdays[6].openTime").isEmpty())
            .andExpect(jsonPath("$.data.version").value(1))
            .andExpect(jsonPath("$.data.effectiveFrom").value(today().toString()))
            .andExpect(jsonPath("$.data.conflictCount").value(0));

        mvc.perform(get("/api/shop/profile").header("Authorization", ownerA))
            .andExpect(jsonPath("$.data.profileCompleted").value(true))
            .andExpect(jsonPath("$.data.missingFields").isEmpty())
            .andExpect(jsonPath("$.data.today.date").value(today().toString()));
        mvc.perform(get("/api/me").header("Authorization", ownerA))
            .andExpect(jsonPath("$.data.shopProfileRequired").value(false));
        // 같은 토큰으로 다음 요청부터 업무 API가 열린다
        mvc.perform(get("/api/items").header("Authorization", ownerA)).andExpect(status().isOk());

        em.flush();
        List<ShopChangeLog> logs = changeLogRepository.findByShopIdOrderByIdAsc(shopA);
        assertThat(logs).extracting(ShopChangeLog::getField)
            .contains("name", "phone", "ownerName", "ownerPhone", "brn", "shopAddress", "brnCheck", "businessHours.MONDAY",
                "businessHours.SUNDAY");
        assertThat(logs).allSatisfy(log -> {
            assertThat(log.getActorType()).isEqualTo("STAFF");
            assertThat(log.getActorId()).isEqualTo(ownerAId);
        });
        assertThat(logs).filteredOn(log -> log.getField().equals("brnCheck")).extracting(ShopChangeLog::getAfterValue)
            .containsExactly("UNCHECKED");
        // 대표자 연락처·사업자등록번호는 값을 남기지 않는다(사용자 결정 2026-12-04)
        assertThat(logs).filteredOn(log -> log.getField().equals("ownerPhone") || log.getField().equals("brn"))
            .hasSize(2)
            .allSatisfy(log -> {
                assertThat(log.getBeforeValue()).isNull();
                assertThat(log.getAfterValue()).isEqualTo("변경됨");
            });
        assertThat(changeLogRepository.findByShopIdOrderByIdAsc(shopB)).isEmpty();
    }

    @Test
    @DisplayName("68 확인 순서: 400 형식(칸별 문구) → 409 CONCURRENT_MODIFICATION(version) → 409 CONFLICT(다른 정비소 BRN, 하이픈 빼고 비교). 자기 BRN 유지는 통과")
    void profileCheckOrder() throws Exception {
        saveProfile(ownerA, "{\"name\":\"\",\"phone\":\"abc\",\"ownerName\":\"" + "가".repeat(31) + "\",\"ownerPhone\":\"1\","
                + "\"brn\":\"123\",\"shopAddress\":\" \",\"version\":null}")
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
            .andExpect(jsonPath("$.error.fieldErrors[?(@.field=='ownerName')].reason").value("대표자 성명은 30자 이하로 입력해 주세요."))
            .andExpect(jsonPath("$.error.fieldErrors[?(@.field=='ownerPhone')].reason").value("숫자와 하이픈만 9~20자로 입력해 주세요."))
            .andExpect(jsonPath("$.error.fieldErrors[?(@.field=='brn')].reason").value("사업자등록번호는 숫자 10자리로 입력해 주세요."))
            .andExpect(jsonPath("$.error.fieldErrors[?(@.field=='version')].reason").value("필수 입력입니다."));

        jdbc.update("UPDATE shop SET brn = '2222222222' WHERE id = ?", shopB);
        // 로그인 때 읽어 둔 정비소 Entity가 JDBC로 바꾼 값을 가리지 않게 한다(요청이 시험 트랜잭션에 합류한다)
        em.flush();
        em.clear();
        // version이 다르면 BRN 중복보다 먼저 409 CONCURRENT_MODIFICATION
        saveProfile(ownerA, profileBody("222-22-22222", 5, "")).andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("CONCURRENT_MODIFICATION"));
        saveProfile(ownerA, profileBody("222-22-22222", 0, "")).andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("CONFLICT"));
        em.flush();
        assertThat(jdbc.queryForObject("SELECT brn FROM shop WHERE id = ?", String.class, shopA)).isEmpty();

        // B 정비소는 자기 BRN을 그대로 두고 저장할 수 있다(brnCheck null — 상태조회 없음)
        saveProfile(ownerB, profileBody("2222222222", 0, "")).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.brnCheck").isEmpty())
            .andExpect(jsonPath("$.data.version").value(1));
    }

    // ---------- 69·70 ----------

    @Test
    @DisplayName("69 미설정: configured false·weekdays 빈 목록·version 0. 정비사도 조회. 70 칸별 400(weekdays[0].closeTime) → 409 version")
    void hoursValidationAndVersion() throws Exception {
        mvc.perform(get("/api/shop/business-hours").header("Authorization", mechanicA))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.configured").value(false))
            .andExpect(jsonPath("$.data.weekdays").isEmpty())
            .andExpect(jsonPath("$.data.closures").isEmpty())
            .andExpect(jsonPath("$.data.version").value(0))
            .andExpect(jsonPath("$.data.effectiveFrom").isEmpty());

        saveHours(ownerA, weekBody("\"18:00\"", "\"09:00\"", "null", "null", 0))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("weekdays[0].closeTime"))
            .andExpect(jsonPath("$.error.fieldErrors[0].reason").value("종료 시각은 시작 시각보다 늦어야 합니다."));
        saveHours(ownerA, weekBody("\"09:00\"", "\"18:00\"", "null", "null", 3))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("CONCURRENT_MODIFICATION"));
        // 사업장정보 version과 따로 센다: 68은 version 0으로 그대로 저장된다
        saveHours(ownerA, weekBody("\"09:00\"", "\"18:00\"", "null", "null", 0)).andExpect(status().isOk());
        saveProfile(ownerA, profileBody("1234567890", 0, "")).andExpect(status().isOk());
    }

    @Test
    @DisplayName("70 걸리는 예약: 오늘 이후 RESERVED만, 이유 4종(밖·정기 휴무·휴게·임시 휴무), 시각순, 차량·고객·담당 이름. 취소·다른 정비소 예약은 없다. 예약은 그대로")
    void hoursConflicts() throws Exception {
        // 71·72는 완료 뒤에 쓴다(08 0.6 새 5번) — 입력 흐름은 completeFlow가 보고, 여기서는 완료 상태로 둔다
        completeAllShops();
        LocalDate monday = today().plusWeeks(1).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        long vehicleA = insertVehicle(shopA, insertCustomer(shopA, "김민수"), "12가0001");
        long vehicleB = insertVehicle(shopB, insertCustomer(shopB, "이영희"), "34나0002");
        long early = insertReservation(shopA, vehicleA, monday.atTime(8, 0), "RESERVED", ownerAId);
        long lunch = insertReservation(shopA, vehicleA, monday.plusDays(1).atTime(12, 30), "RESERVED", ownerAId);
        long sunday = insertReservation(shopA, vehicleA, monday.plusDays(6).atTime(10, 0), "RESERVED", ownerAId);
        insertReservation(shopA, vehicleA, monday.plusDays(2).atTime(10, 0), "RESERVED", ownerAId);   // 영업시간 안
        insertReservation(shopA, vehicleA, monday.atTime(7, 0), "CANCELED", ownerAId);               // 취소는 안내 안 함
        insertReservation(shopB, vehicleB, monday.atTime(7, 0), "RESERVED", ownerBId);               // 다른 정비소
        long closureDay = insertReservation(shopA, vehicleA, monday.plusDays(3).atTime(10, 0), "RESERVED", ownerAId);

        String body = saveHours(ownerA, weekBody("\"09:00\"", "\"18:00\"", "\"12:00\"", "\"13:00\"", 0))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(JsonPath.<List<Integer>>read(body, "$.data.conflicts[*].reservationId"))
            .containsExactly((int) early, (int) lunch, (int) sunday);
        assertThat(JsonPath.<List<String>>read(body, "$.data.conflicts[*].reason"))
            .containsExactly("OUTSIDE_HOURS", "BREAK", "CLOSED_DAY");
        assertThat(JsonPath.<Integer>read(body, "$.data.conflictCount")).isEqualTo(3);
        assertThat(JsonPath.<String>read(body, "$.data.conflicts[0].plateNumber")).isEqualTo("12가0001");
        assertThat(JsonPath.<String>read(body, "$.data.conflicts[0].customerName")).isEqualTo("김민수");
        assertThat(JsonPath.<String>read(body, "$.data.conflicts[0].assigneeName")).isEqualTo("own_" + suffix);

        // 71: 그날 RESERVED 예약이 CLOSURE로 걸린다. 같은 날짜 다시 → 409 CONFLICT
        mvc.perform(post("/api/shop/closures").header("Authorization", ownerA).contentType(MediaType.APPLICATION_JSON)
                .content("{\"date\":\"" + monday.plusDays(3) + "\",\"reason\":\"  설비 점검  \"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.date").value(monday.plusDays(3).toString()))
            .andExpect(jsonPath("$.data.reason").value("설비 점검"))
            .andExpect(jsonPath("$.data.conflicts[0].reservationId").value(closureDay))
            .andExpect(jsonPath("$.data.conflicts[0].reason").value("CLOSURE"))
            .andExpect(jsonPath("$.data.conflictCount").value(1));
        mvc.perform(post("/api/shop/closures").header("Authorization", ownerA).contentType(MediaType.APPLICATION_JSON)
                .content("{\"date\":\"" + monday.plusDays(3) + "\"}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("CONFLICT"));

        em.flush();
        // 예약은 자동 취소·변경하지 않는다
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM reservation WHERE shop_id = ? AND status = 'RESERVED'",
            Integer.class, shopA)).isEqualTo(5);
    }

    // ---------- 71·72 ----------

    @Test
    @DisplayName("71 운영시간 미설정이면 걸리는 예약 없음, 어제 400 date. 69 closures 날짜순. 72 지우면 { date }, 없는 날짜·다른 정비소 날짜 404")
    void closures() throws Exception {
        // 71·72는 완료 뒤에 쓴다(08 0.6 새 5번) — 입력 흐름은 completeFlow가 보고, 여기서는 완료 상태로 둔다
        completeAllShops();
        LocalDate later = today().plusDays(10);
        addClosure(ownerA, "{\"date\":\"" + later + "\"}").andExpect(status().isOk())
            .andExpect(jsonPath("$.data.reason").isEmpty())
            .andExpect(jsonPath("$.data.conflicts").isEmpty())
            .andExpect(jsonPath("$.data.conflictCount").value(0));
        addClosure(ownerA, "{\"date\":\"" + today() + "\",\"reason\":\"오늘 휴무\"}").andExpect(status().isOk());
        addClosure(ownerA, "{\"date\":\"" + today().minusDays(1) + "\"}").andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("date"))
            .andExpect(jsonPath("$.error.fieldErrors[0].reason").value("오늘 이후 날짜를 골라 주세요."));
        // B 정비소는 같은 날짜를 따로 쓸 수 있다
        addClosure(ownerB, "{\"date\":\"" + later + "\"}").andExpect(status().isOk());

        mvc.perform(get("/api/shop/business-hours").header("Authorization", ownerA))
            .andExpect(jsonPath("$.data.closures[*].date").value(org.hamcrest.Matchers.contains(today().toString(), later.toString())));

        mvc.perform(delete("/api/shop/closures/" + later).header("Authorization", ownerA))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.date").value(later.toString()));
        mvc.perform(delete("/api/shop/closures/" + later).header("Authorization", ownerA))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        // B 정비소의 같은 날짜 휴무는 남아 있다
        em.flush();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM shop_closure WHERE shop_id = ?", Integer.class, shopB)).isEqualTo(1);
    }

    // ---------- 권한 ----------

    @Test
    @DisplayName("68·70·71·72·73 정비사 403 FORBIDDEN, 67·69 정비사 200. 73 사장은 59와 같은 모양(키 없으면 UNAVAILABLE)")
    void ownerOnlyWrites() throws Exception {
        saveProfile(mechanicA, profileBody("1234567890", 0, "")).andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
        saveHours(mechanicA, weekBody("\"09:00\"", "\"18:00\"", "null", "null", 0)).andExpect(status().isForbidden());
        addClosure(mechanicA, "{\"date\":\"" + today().plusDays(1) + "\"}").andExpect(status().isForbidden());
        mvc.perform(delete("/api/shop/closures/" + today().plusDays(1)).header("Authorization", mechanicA))
            .andExpect(status().isForbidden());
        mvc.perform(get("/api/shop/address-search").param("keyword", "세종대로").header("Authorization", mechanicA))
            .andExpect(status().isForbidden());

        mvc.perform(get("/api/shop/address-search").param("keyword", "세종대로").header("Authorization", ownerA))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status").value("UNAVAILABLE"))
            .andExpect(jsonPath("$.data.items").isEmpty())
            .andExpect(jsonPath("$.data.size").value(10));
        mvc.perform(get("/api/shop/address-search").param("keyword", "세").header("Authorization", ownerA))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors[0].field").value("keyword"));
    }

    // ---------- helpers ----------

    /** 로그인 때 읽어 둔 정비소 Entity가 JDBC로 바꾼 완료 시각을 가리지 않게 비운다(요청이 시험 트랜잭션에 합류한다) */
    private void completeAllShops() {
        TestShopProfile.completeAll(jdbc);
        em.flush();
        em.clear();
    }

    private LocalDate today() {
        return LocalDate.now(clock);
    }

    private static String profileBody(String brn, int version, String extra) {
        return "{\"name\":\"차곡카센터\",\"phone\":\"02-0000-0001\",\"ownerName\":\" 박사장 \",\"ownerPhone\":\"010-1234-5678\","
            + "\"brn\":\"" + brn + "\",\"shopAddress\":\"서울특별시 중구 세종대로 110\",\"version\":" + version + extra + "}";
    }

    /** 월~토는 같은 시각, 일요일은 휴무 */
    private static String weekBody(String open, String close, String breakStart, String breakEnd, int version) {
        StringBuilder days = new StringBuilder();
        for (int i = 0; i < WEEK.length; i++) {
            if (i > 0) {
                days.append(',');
            }
            if (i == 6) {
                days.append("{\"weekday\":\"SUNDAY\",\"closed\":true,\"openTime\":null,\"closeTime\":null,\"breakStart\":null,\"breakEnd\":null}");
            } else {
                days.append("{\"weekday\":\"").append(WEEK[i]).append("\",\"closed\":false,\"openTime\":").append(open)
                    .append(",\"closeTime\":").append(close).append(",\"breakStart\":").append(breakStart)
                    .append(",\"breakEnd\":").append(breakEnd).append('}');
            }
        }
        return "{\"weekdays\":[" + days + "],\"version\":" + version + "}";
    }

    private ResultActions saveProfile(String token, String body) throws Exception {
        // 요청들이 시험 트랜잭션 하나의 영속성 컨텍스트를 같이 쓴다. 68의 refresh가 앞 요청의 flush 안 된 변경을 버리지 않게 먼저 내보낸다
        em.flush();
        em.clear();
        return mvc.perform(put("/api/shop/profile").header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions saveHours(String token, String body) throws Exception {
        return mvc.perform(put("/api/shop/business-hours").header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
            .content(body));
    }

    private ResultActions addClosure(String token, String body) throws Exception {
        return mvc.perform(post("/api/shop/closures").header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private String login(String loginId) throws Exception {
        String body = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"loginId\":\"" + loginId + "\",\"password\":\"" + TEMP + "\"}"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return "Bearer " + JsonPath.<String>read(body, "$.data.accessToken");
    }

    private long insertShop(String name) {
        jdbc.update("INSERT INTO shop (name, phone, created_at) VALUES (?, ?, ?)", name, "02-000-0000", LocalDateTime.now());
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private long insertStaff(long shop, String loginId, String role) {
        jdbc.update("""
            INSERT INTO staff (shop_id, login_id, password_hash, name, role, password_change_required, created_at)
            VALUES (?, ?, ?, ?, ?, FALSE, ?)
            """, shop, loginId, encoder.encode(TEMP), loginId, role, LocalDateTime.now());
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private long insertCustomer(long shop, String name) {
        jdbc.update("INSERT INTO customer (shop_id, name, phone, consent, created_at, updated_at) VALUES (?, ?, ?, TRUE, NOW(), NOW())",
            shop, name, "010-0000-0000");
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private long insertVehicle(long shop, long customer, String plate) {
        jdbc.update("INSERT INTO vehicle (shop_id, customer_id, plate_number, model, created_at, updated_at) VALUES (?, ?, ?, ?, NOW(), NOW())",
            shop, customer, plate, "쏘나타");
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private long insertReservation(long shop, long vehicle, LocalDateTime at, String status, long staff) {
        jdbc.update("INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, assignee_staff_id, created_by_staff_id,"
                + " canceled_at, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, NOW(), NOW())",
            shop, vehicle, at, status, staff, staff, "CANCELED".equals(status) ? LocalDateTime.now() : null);
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }
}
