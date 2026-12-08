package com.wanted.chagok.domain.item;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wanted.chagok.domain.item.controller.ItemController;
import com.wanted.chagok.domain.item.dto.ItemCreateRequest;
import com.wanted.chagok.domain.item.dto.ItemListResponse;
import com.wanted.chagok.domain.item.dto.ItemUpdateRequest;
import com.wanted.chagok.domain.item.service.ItemService;
import com.wanted.chagok.global.auth.TestJwts;
import com.wanted.chagok.global.config.ClockConfig;
import com.wanted.chagok.global.config.JacksonConfig;
import com.wanted.chagok.global.auth.TestAccountStatusConfig;
import com.wanted.chagok.global.config.SecurityConfig;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.global.error.GlobalExceptionHandler;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * API 13 (08 5장 앞): 실제 보안 규칙·전역 처리기를 거친 요청/응답 모양. Service는 목(DB 없음).
 * 정렬·정비소 격리 쿼리(X7)는 {@link ItemServiceDbTest}.
 */
@WebMvcTest(ItemController.class)
@Import({SecurityConfig.class, TestAccountStatusConfig.class, ClockConfig.class, JacksonConfig.class, GlobalExceptionHandler.class})
@TestPropertySource(properties = "chagok.jwt.secret=" + ItemControllerTest.SECRET)
class ItemControllerTest {

    static final String SECRET = "test-secret-test-secret-test-secret-0123456789";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private ItemService itemService;

    private String token(long shopId, String role) {
        return "Bearer " + TestJwts.sign(SECRET, TestJwts.staff(7, shopId, role, Instant.now().plusSeconds(3_600)));
    }

    @Test
    @DisplayName("13: 토큰의 shopId로 조회하고 08 모양(data는 배열)으로 응답")
    void list_usesTokenShopAndReturnsSpecShape() throws Exception {
        when(itemService.listItems(1L)).thenReturn(List.of(
            new ItemListResponse(1, "ENGINE_OIL", "엔진오일", 6, 10_000, true, 1),
            new ItemListResponse(2, "AIR_CLEANER", "에어클리너", 12, 15_000, true, 2)));

        mvc.perform(get("/api/items").header("Authorization", token(1, "MECHANIC")))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.error").isEmpty())
            .andExpect(jsonPath("$.data.length()").value(2))
            .andExpect(jsonPath("$.data[0].itemId").value(1))
            .andExpect(jsonPath("$.data[0].code").value("ENGINE_OIL"))
            .andExpect(jsonPath("$.data[0].name").value("엔진오일"))
            .andExpect(jsonPath("$.data[0].cycleMonths").value(6))
            .andExpect(jsonPath("$.data[0].cycleKm").value(10_000))
            .andExpect(jsonPath("$.data[0].active").value(true))
            .andExpect(jsonPath("$.data[0].sortOrder").value(1))
            .andExpect(jsonPath("$.data[1].code").value("AIR_CLEANER"));
    }

    @Test
    @DisplayName("X7·X8: 요청의 shopId=2는 무시하고 토큰의 shopId(1)로 조회")
    void x7_queryShopIdIsIgnored() throws Exception {
        when(itemService.listItems(anyLong())).thenReturn(List.of());

        mvc.perform(get("/api/items").param("shopId", "2").header("Authorization", token(1, "OWNER")))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data").isArray());

        verify(itemService).listItems(1L);
    }

    @Test
    @DisplayName("토큰 없음 401, 서비스 관리자 토큰 403 (X9·X10)")
    void list_authRules() throws Exception {
        mvc.perform(get("/api/items")).andExpect(status().isUnauthorized());

        String admin = "Bearer " + TestJwts.sign(SECRET, TestJwts.admin(1, Instant.now().plusSeconds(3_600)));
        mvc.perform(get("/api/items").header("Authorization", admin)).andExpect(status().isForbidden());
    }

    // ---- API 27 ----

    @Test
    @DisplayName("27: 사장이 토큰의 shopId로 수정하고 13의 항목 하나 모양으로 응답")
    void update_ownerReturnsItem() throws Exception {
        when(itemService.updateItem(anyLong(), anyLong(), any()))
            .thenReturn(new ItemListResponse(3, "AC_FILTER", "에어컨필터", 8, 12_000, false, 3));

        mvc.perform(patch("/api/items/3").param("shopId", "2").header("Authorization", token(1, "OWNER"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"cycleMonths\":8,\"cycleKm\":12000,\"active\":false}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.itemId").value(3))
            .andExpect(jsonPath("$.data.cycleMonths").value(8))
            .andExpect(jsonPath("$.data.active").value(false));

        verify(itemService).updateItem(1L, 3L, new ItemUpdateRequest(8, 12_000, false));
    }

    @Test
    @DisplayName("27: 정비사 403, 서비스 관리자 403, 토큰 없음 401")
    void update_roleRules() throws Exception {
        String admin = "Bearer " + TestJwts.sign(SECRET, TestJwts.admin(1, Instant.now().plusSeconds(3_600)));
        String body = "{\"active\":false}";

        mvc.perform(patch("/api/items/3").header("Authorization", token(1, "MECHANIC"))
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
        mvc.perform(patch("/api/items/3").header("Authorization", admin)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
        mvc.perform(patch("/api/items/3").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isUnauthorized());

        verify(itemService, never()).updateItem(anyLong(), anyLong(), any());
    }

    @Test
    @DisplayName("27: 0·음수·범위 밖 값은 400 INVALID_INPUT과 fieldErrors")
    void update_invalidValues() throws Exception {
        for (String body : new String[] {"{\"cycleMonths\":0}", "{\"cycleMonths\":-1}", "{\"cycleMonths\":32768}",
            "{\"cycleKm\":0}", "{\"cycleKm\":-5}"}) {
            mvc.perform(patch("/api/items/3").header("Authorization", token(1, "OWNER"))
                    .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.error.fieldErrors.length()").value(1));
        }
        mvc.perform(patch("/api/items/3").header("Authorization", token(1, "OWNER"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"cycleMonths\":\"abc\"}"))
            .andExpect(status().isBadRequest());

        verify(itemService, never()).updateItem(anyLong(), anyLong(), any());
    }

    // ---- API 56 (P1-보완 03-4, chagok-docs#316) ----

    @Test
    @DisplayName("56: 사장이 토큰의 shopId로 추가하고(요청 shopId 무시, X8) 이름은 앞뒤 공백을 지워 넘기며 13의 항목 한 건 모양으로 응답")
    void create_ownerReturnsItem() throws Exception {
        when(itemService.createItem(anyLong(), any()))
            .thenReturn(new ItemListResponse(7, "CUSTOM_1", "냉각수", 24, 40_000, true, 7));

        mvc.perform(post("/api/items").header("Authorization", token(1, "OWNER")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"shopId\":2,\"code\":\"ENGINE_OIL\",\"name\":\"  냉각수 \",\"cycleMonths\":24,\"cycleKm\":40000}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.data.itemId").value(7))
            .andExpect(jsonPath("$.data.code").value("CUSTOM_1"))
            .andExpect(jsonPath("$.data.name").value("냉각수"))
            .andExpect(jsonPath("$.data.cycleMonths").value(24))
            .andExpect(jsonPath("$.data.cycleKm").value(40_000))
            .andExpect(jsonPath("$.data.active").value(true))
            .andExpect(jsonPath("$.data.sortOrder").value(7));

        verify(itemService).createItem(1L, new ItemCreateRequest("냉각수", 24, 40_000));
    }

    @Test
    @DisplayName("56: 정비사 403, 서비스 관리자 403, 토큰 없음 401 — 서비스까지 가지 않는다")
    void create_roleRules() throws Exception {
        String admin = "Bearer " + TestJwts.sign(SECRET, TestJwts.admin(1, Instant.now().plusSeconds(3_600)));
        String body = "{\"name\":\"냉각수\",\"cycleMonths\":24,\"cycleKm\":40000}";

        mvc.perform(post("/api/items").header("Authorization", token(1, "MECHANIC"))
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
        mvc.perform(post("/api/items").header("Authorization", admin)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
        mvc.perform(post("/api/items").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isUnauthorized());

        verify(itemService, never()).createItem(anyLong(), any());
    }

    @Test
    @DisplayName("56: 빠짐·공백만·30자 초과·0·범위 밖은 400 INVALID_INPUT, 그 필드와 27과 같은 문구")
    void create_invalidValues() throws Exception {
        String[][] cases = {
            {"{\"cycleMonths\":6,\"cycleKm\":1000}", "name", "필수 입력입니다."},
            {"{\"name\":\"   \",\"cycleMonths\":6,\"cycleKm\":1000}", "name", "필수 입력입니다."},
            {"{\"name\":\"" + "가".repeat(31) + "\",\"cycleMonths\":6,\"cycleKm\":1000}", "name", "30자 이하로 입력해 주세요."},
            {"{\"name\":\"냉각수\",\"cycleKm\":1000}", "cycleMonths", "필수 입력입니다."},
            {"{\"name\":\"냉각수\",\"cycleMonths\":0,\"cycleKm\":1000}", "cycleMonths", "1 이상이어야 합니다."},
            {"{\"name\":\"냉각수\",\"cycleMonths\":32768,\"cycleKm\":1000}", "cycleMonths", "32767 이하여야 합니다."},
            {"{\"name\":\"냉각수\",\"cycleMonths\":6}", "cycleKm", "필수 입력입니다."},
            {"{\"name\":\"냉각수\",\"cycleMonths\":6,\"cycleKm\":0}", "cycleKm", "1 이상이어야 합니다."},
        };
        for (String[] c : cases) {
            mvc.perform(post("/api/items").header("Authorization", token(1, "OWNER"))
                    .contentType(MediaType.APPLICATION_JSON).content(c[0]))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.error.fieldErrors.length()").value(1))
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value(c[1]))
                .andExpect(jsonPath("$.error.fieldErrors[0].reason").value(c[2]));
        }
        // 30자는 통과(앞뒤 공백은 지운 뒤 센다)
        when(itemService.createItem(anyLong(), any())).thenReturn(new ItemListResponse(7, "CUSTOM_1", "가".repeat(30), 6, 1000, true, 7));
        mvc.perform(post("/api/items").header("Authorization", token(1, "OWNER")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\" " + "가".repeat(30) + " \",\"cycleMonths\":6,\"cycleKm\":1000}"))
            .andExpect(status().isOk());
    }

    @Test
    @DisplayName("56: 같은 이름은 409 CONFLICT(fieldErrors 빈 배열, 문구에 이름 없음)")
    void create_duplicateIsConflict() throws Exception {
        when(itemService.createItem(anyLong(), any())).thenThrow(new BusinessException(ErrorCode.CONFLICT));

        mvc.perform(post("/api/items").header("Authorization", token(1, "OWNER")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"엔진오일\",\"cycleMonths\":6,\"cycleKm\":1000}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("CONFLICT"))
            .andExpect(jsonPath("$.error.fieldErrors").isEmpty())
            .andExpect(jsonPath("$.error.message").value("이미 사용 중인 값입니다."));
    }
}
