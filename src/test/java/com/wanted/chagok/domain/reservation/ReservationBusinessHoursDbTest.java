package com.wanted.chagok.domain.reservation;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.wanted.chagok.global.auth.TestShopProfile;
import com.wanted.chagok.global.auth.TestTermsAgreement;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.TemporalAdjusters;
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
 * P2-E1 16·19 운영시간 검사를 HTTP로 (chagok-docs#335 계약 2장·기본값 2). 운영시간은 70으로 저장하고(월~토 09:00~18:00, 휴게 12:00~13:00,
 * 일요일 정기 휴무), 임시 휴무는 71로 넣는다. 정비소 행 공유 잠금(FOR SHARE) SQL이 실제 MySQL에서 도는 것도 여기서 본다.
 * 70·71과 동시에 들어오는 경합은 이 시험이 보지 않는다(단위 시험이 잠금 순서를 보고, 2026-12-07 로컬 실서버에서 70·16·19 동시 호출 40라운드로
 * 교착·conflicts 누락 없음을 확인 — chagok-backend#232 댓글). 앱 전체가 뜨므로 MySQL이 필요하다({@code ./gradlew dbTest}). 데이터는 롤백한다.
 */
@Tag("db")
@SpringBootTest(properties = {"chagok.public-data.juso.api-key=", "chagok.public-data.nts.service-key="})
@AutoConfigureMockMvc
@Transactional
class ReservationBusinessHoursDbTest {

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

    @jakarta.persistence.PersistenceContext
    private jakarta.persistence.EntityManager em;

    private final String suffix = UUID.randomUUID().toString().substring(0, 8);
    private long shopA;
    private long ownerAId;
    private long customerA;
    private String ownerA;
    private String ownerB;
    private int plate;

    /** 다음 주 월요일(오늘이 월요일이어도 다음 주) — 지난 날짜 400과 섞이지 않게 */
    private LocalDate monday;

    @BeforeEach
    void data() throws Exception {
        shopA = insertShop("A정비소" + suffix);
        long shopB = insertShop("B정비소" + suffix);
        ownerAId = insertStaff(shopA, "own_" + suffix, "OWNER");
        insertStaff(shopB, "ownb_" + suffix, "OWNER");
        TestTermsAgreement.agreeShop(jdbc, shopA);
        TestTermsAgreement.agreeShop(jdbc, shopB);
        TestShopProfile.complete(jdbc, shopA);
        TestShopProfile.complete(jdbc, shopB);
        customerA = insertCustomer(shopA);
        ownerA = login("own_" + suffix);
        ownerB = login("ownb_" + suffix);
        monday = LocalDate.now(clock).with(TemporalAdjusters.next(DayOfWeek.MONDAY));
    }

    @Test
    @DisplayName("운영시간 미설정이면 지금처럼 제한 없음 — 다른 정비소(B)가 운영시간을 저장해도 A의 22:00·일요일 예약은 200(X 격리)")
    void unconfiguredNoLimit() throws Exception {
        saveHours(ownerB).andExpect(status().isOk());

        create(newVehicle(), monday.atTime(22, 0)).andExpect(status().isOk());
        create(newVehicle(), monday.plusDays(6).atTime(10, 0)).andExpect(status().isOk());
    }

    @Test
    @DisplayName("16: 영업시간 밖·경계(18:00 종료는 밖, 09:00 시작은 안)·휴게·정기 휴무·임시 휴무는 400 OUTSIDE_BUSINESS_HOURS + details.reason, 안이면 200")
    void createChecks() throws Exception {
        saveHours(ownerA).andExpect(status().isOk());
        flushAndClear();
        mvc.perform(post("/api/shop/closures").header("Authorization", ownerA).contentType(MediaType.APPLICATION_JSON)
                .content("{\"date\":\"" + monday.plusDays(1) + "\"}"))
            .andExpect(status().isOk());

        expectOutside(create(newVehicle(), monday.atTime(18, 0)), "OUTSIDE_HOURS");
        expectOutside(create(newVehicle(), monday.atTime(8, 30)), "OUTSIDE_HOURS");
        expectOutside(create(newVehicle(), monday.atTime(12, 30)), "BREAK");
        expectOutside(create(newVehicle(), monday.plusDays(6).atTime(10, 0)), "CLOSED_DAY");
        expectOutside(create(newVehicle(), monday.plusDays(1).atTime(10, 0)), "CLOSURE");

        create(newVehicle(), monday.atTime(9, 0)).andExpect(status().isOk());
        create(newVehicle(), monday.atTime(13, 0)).andExpect(status().isOk());
        create(newVehicle(), monday.atTime(17, 30)).andExpect(status().isOk());
    }

    @Test
    @DisplayName("16: 형식 400(30분 단위)이 운영시간 400보다 먼저")
    void formatBeforeHours() throws Exception {
        saveHours(ownerA).andExpect(status().isOk());
        create(newVehicle(), monday.atTime(20, 10))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"));
    }

    @Test
    @DisplayName("19: 일시를 걸리는 시각으로 바꾸면 400 + reason(예약 그대로). 운영시간이 바뀌어 걸린 예약도 메모·같은 일시 저장은 200, 안으로 옮기면 200")
    void updateChecks() throws Exception {
        long inside = insertReservation(newVehicle(), monday.atTime(10, 0));
        long onSunday = insertReservation(newVehicle(), monday.plusDays(6).atTime(10, 0)); // 운영시간 저장 전에 잡힌 예약
        saveHours(ownerA).andExpect(status().isOk());

        expectOutside(change(inside, "{\"version\":0,\"reservedAt\":\"" + monday.atTime(12, 0) + ":00\"}"), "BREAK");
        flushAndClear();
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject(
            "SELECT reserved_at FROM reservation WHERE id = ?", LocalDateTime.class, inside)).isEqualTo(monday.atTime(10, 0));

        change(onSunday, "{\"version\":0,\"purpose\":{\"memo\":\"전화해 옮기기\"}}").andExpect(status().isOk());
        change(onSunday, "{\"version\":1,\"reservedAt\":\"" + monday.plusDays(6).atTime(10, 0) + ":00\","
            + "\"purpose\":{\"memo\":\"같은 일시\"}}").andExpect(status().isOk());
        change(onSunday, "{\"version\":2,\"reservedAt\":\"" + monday.atTime(11, 0) + ":00\"}").andExpect(status().isOk());
    }

    @Test
    @DisplayName("경계(dyk816 리뷰): 종료 30분 전 마지막 칸(17:30)·휴게 종료 시각(13:00)은 안, 휴게 시작(12:00)은 BREAK, 자정 00:00은 OUTSIDE_HOURS")
    void boundaries() throws Exception {
        saveHours(ownerA).andExpect(status().isOk());

        create(newVehicle(), monday.atTime(17, 30)).andExpect(status().isOk());
        create(newVehicle(), monday.atTime(13, 0)).andExpect(status().isOk());
        expectOutside(create(newVehicle(), monday.atTime(12, 0)), "BREAK");
        expectOutside(create(newVehicle(), monday.plusDays(1).atTime(0, 0)), "OUTSIDE_HOURS");
    }

    @Test
    @DisplayName("정비사도 같은 검사(dyk816 리뷰): 정비사 토큰으로 16 운영시간 밖 400·안 200, 19 휴게로 옮기면 400·안으로 옮기면 200")
    void mechanicGetsSameCheck() throws Exception {
        long mechanicId = insertStaff(shopA, "mech_" + suffix, "MECHANIC");
        String mechanic = login("mech_" + suffix);
        saveHours(ownerA).andExpect(status().isOk());

        expectOutside(createAs(mechanic, mechanicId, newVehicle(), monday.atTime(18, 0)), "OUTSIDE_HOURS");
        createAs(mechanic, mechanicId, newVehicle(), monday.atTime(10, 0)).andExpect(status().isOk());

        long reservation = insertReservation(newVehicle(), monday.atTime(15, 0));
        flushAndClear();
        expectOutside(mvc.perform(patch("/api/reservations/" + reservation).header("Authorization", mechanic)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"version\":0,\"reservedAt\":\"" + monday.atTime(12, 30) + ":00\"}")), "BREAK");
        flushAndClear();
        mvc.perform(patch("/api/reservations/" + reservation).header("Authorization", mechanic)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":0,\"reservedAt\":\"" + monday.atTime(16, 0) + ":00\"}"))
            .andExpect(status().isOk());
    }

    @Test
    @DisplayName("19: RESERVED가 아닌(완료·취소) 예약에 운영시간 밖 일시를 보내면 409 INVALID_STATUS_TRANSITION이 운영시간 400보다 먼저, 예약 그대로(dyk816 #252 사후 리뷰 ①)")
    void statusBeforeHoursOnUpdate() throws Exception {
        saveHours(ownerA).andExpect(status().isOk());
        for (String done : new String[] {"COMPLETED", "CANCELED"}) {
            long id = insertReservation(newVehicle(), monday.atTime(10, 0), done);
            change(id, "{\"version\":0,\"reservedAt\":\"" + monday.atTime(12, 30) + ":00\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("INVALID_STATUS_TRANSITION"));
            flushAndClear();
            org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject(
                "SELECT reserved_at FROM reservation WHERE id = ?", LocalDateTime.class, id)).as(done).isEqualTo(monday.atTime(10, 0));
        }
    }

    @Test
    @DisplayName("16 contactLogId: 운영시간 밖이면 400 OUTSIDE_BUSINESS_HOURS이고 연락은 연결되지 않은 채로 남아, 같은 연락으로 운영시간 안 등록은 200(dyk816 #252 사후 리뷰 ①)")
    void contactLinkNotLeftOnHoursReject() throws Exception {
        saveHours(ownerA).andExpect(status().isOk());
        jdbc.update("INSERT INTO contact_log (shop_id, customer_id, result, memo, contacted_at, staff_id, created_at)"
            + " VALUES (?, ?, 'RESERVED', NULL, NOW(), ?, NOW())", shopA, customerA, ownerAId);
        long contactLogId = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);

        expectOutside(createWithContact(newVehicle(), monday.atTime(18, 0), contactLogId), "OUTSIDE_HOURS");
        flushAndClear();
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject(
            "SELECT COUNT(*) FROM reservation WHERE contact_log_id = ?", Long.class, contactLogId)).isZero();

        createWithContact(newVehicle(), monday.atTime(10, 0), contactLogId).andExpect(status().isOk());
        flushAndClear();
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject(
            "SELECT COUNT(*) FROM reservation WHERE contact_log_id = ?", Long.class, contactLogId)).isEqualTo(1L);
    }

    // ---------- helpers ----------

    private ResultActions createWithContact(long vehicle, LocalDateTime at, long contactLogId) throws Exception {
        flushAndClear();
        return mvc.perform(post("/api/reservations").header("Authorization", ownerA).contentType(MediaType.APPLICATION_JSON)
            .content("{\"vehicleId\":" + vehicle + ",\"reservedAt\":\"" + at.withNano(0) + ":00\",\"assigneeId\":" + ownerAId
                + ",\"contactLogId\":" + contactLogId + "}"));
    }

    private void expectOutside(ResultActions result, String reason) throws Exception {
        result.andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.code").value("OUTSIDE_BUSINESS_HOURS"))
            .andExpect(jsonPath("$.error.details.reason").value(reason));
    }

    /** 요청들이 시험 트랜잭션 하나의 영속성 컨텍스트를 같이 쓴다. 앞 요청의 변경을 내보내고 비워 다음 요청이 DB 값을 읽게 한다 */
    private void flushAndClear() {
        em.flush();
        em.clear();
    }

    /** 월~토 09:00~18:00, 휴게 12:00~13:00, 일요일 정기 휴무 */
    private ResultActions saveHours(String token) throws Exception {
        StringBuilder days = new StringBuilder();
        for (int i = 0; i < WEEK.length; i++) {
            if (i > 0) {
                days.append(',');
            }
            days.append(i == 6
                ? "{\"weekday\":\"SUNDAY\",\"closed\":true}"
                : "{\"weekday\":\"" + WEEK[i] + "\",\"closed\":false,\"openTime\":\"09:00\",\"closeTime\":\"18:00\","
                    + "\"breakStart\":\"12:00\",\"breakEnd\":\"13:00\"}");
        }
        flushAndClear();
        return mvc.perform(put("/api/shop/business-hours").header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
            .content("{\"weekdays\":[" + days + "],\"version\":0}"));
    }

    private ResultActions create(long vehicle, LocalDateTime at) throws Exception {
        return createAs(ownerA, ownerAId, vehicle, at);
    }

    private ResultActions createAs(String token, long assigneeId, long vehicle, LocalDateTime at) throws Exception {
        flushAndClear();
        return mvc.perform(post("/api/reservations").header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
            .content("{\"vehicleId\":" + vehicle + ",\"reservedAt\":\"" + at.toLocalDate() + "T" + at.toLocalTime().withNano(0)
                + (at.toLocalTime().getSecond() == 0 ? ":00" : "") + "\",\"assigneeId\":" + assigneeId + "}"));
    }

    private ResultActions change(long reservationId, String body) throws Exception {
        flushAndClear();
        return mvc.perform(patch("/api/reservations/" + reservationId).header("Authorization", ownerA)
            .contentType(MediaType.APPLICATION_JSON).content(body));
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

    private long insertCustomer(long shop) {
        jdbc.update("INSERT INTO customer (shop_id, name, phone, consent, created_at, updated_at) VALUES (?, ?, ?, TRUE, NOW(), NOW())",
            shop, "김고객", "010-0000-0000");
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    /** 차량 하나에 유효 예약 하나(R3)라 예약마다 새 차량 */
    private long newVehicle() {
        jdbc.update("INSERT INTO vehicle (shop_id, customer_id, plate_number, model, created_at, updated_at) VALUES (?, ?, ?, ?, NOW(), NOW())",
            shopA, customerA, "12가" + (1000 + plate++), "쏘나타");
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private long insertReservation(long vehicle, LocalDateTime at) {
        return insertReservation(vehicle, at, "RESERVED");
    }

    private long insertReservation(long vehicle, LocalDateTime at, String status) {
        jdbc.update("INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, assignee_staff_id, created_by_staff_id,"
                + " created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, NOW(), NOW())",
            shopA, vehicle, at, status, ownerAId, ownerAId);
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }
}
