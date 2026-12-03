package com.wanted.chagok.domain.contact;

import static org.assertj.core.api.Assertions.assertThat;

import com.wanted.chagok.domain.contact.api.MessageTemplateReader;
import com.wanted.chagok.domain.contact.api.MessageTemplateVariables;
import com.wanted.chagok.domain.contact.dto.MessageTemplateItem;
import com.wanted.chagok.domain.contact.service.MessageTemplateService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * X24 문자 템플릿 정비소 격리 (P2-A2, chagok-docs#323 계약). API 62~64에는 경로에 정비소 id가 없어 「남의 id → 404」 대신
 * 「한 정비소의 저장·되돌리기가 다른 정비소의 본문·번호·문자 초안(API 28이 읽는 본문)에 닿지 않는다」를 본다.
 * 모든 조회·삭제 조건에 토큰의 {@code shopId}가 들어가는지(Repository)가 이 시험의 대상이다.
 * 빈 MySQL이 필요하다({@code ./gradlew dbTest}).
 */
@Tag("db")
@SpringBootTest
class MessageTemplateIsolationDbTest {

    private static final String A_BODY = "[A정비소 전용] {차량목록}";
    private static final String B_BODY = "[B정비소 전용] {차량목록}";

    @Autowired
    private MessageTemplateService service;

    @Autowired
    private MessageTemplateReader reader; // API 28이 쓰는 읽기 경로

    @Autowired
    private JdbcTemplate jdbc;

    private long shopA;
    private long ownerA;
    private long shopB;
    private long ownerB;

    @BeforeEach
    void data() {
        shopA = insertShop("X24-A정비소", "02-900-0241");
        ownerA = insertOwner(shopA, "x24-owner-a");
        shopB = insertShop("X24-B정비소", "02-900-0242");
        ownerB = insertOwner(shopB, "x24-owner-b");
    }

    @AfterEach
    void cleanUp() {
        for (long shop : new long[] {shopA, shopB}) {
            jdbc.update("DELETE FROM message_template WHERE shop_id = ?", shop);
            jdbc.update("DELETE FROM staff WHERE shop_id = ?", shop);
            jdbc.update("DELETE FROM shop WHERE id = ?", shop);
        }
    }

    @Test
    @DisplayName("X24-1 A가 저장해도 B의 목록(62)은 기본 문장·version 0이고, B의 문자 초안 본문(28)도 기본이다")
    void aSave_isInvisibleToB() {
        service.save(shopA, ownerA, "CYCLE", A_BODY, 0);

        MessageTemplateItem seenByB = service.list(shopB).items().get(0);
        assertThat(seenByB.isDefault()).isTrue();
        assertThat(seenByB.version()).isZero();
        assertThat(seenByB.body()).isEqualTo(MessageTemplateVariables.DEFAULT_CYCLE_BODY);
        assertThat(reader.getCycleBodyOrDefault(shopB)).isEqualTo(MessageTemplateVariables.DEFAULT_CYCLE_BODY);
        assertThat(reader.getCycleBodyOrDefault(shopA)).isEqualTo(A_BODY);
    }

    @Test
    @DisplayName("X24-2 B가 기본으로 되돌려도(64) A의 본문은 그대로이고, 되돌리기는 B에 행이 없어도 A를 지우지 않는다")
    void bReset_doesNotTouchA() {
        service.save(shopA, ownerA, "CYCLE", A_BODY, 0);

        service.reset(shopB, "CYCLE"); // B는 행이 없다 — 멱등이어야 하고 A의 행을 지우면 안 된다

        assertThat(reader.getCycleBodyOrDefault(shopA)).isEqualTo(A_BODY);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM message_template WHERE shop_id = ?", Long.class, shopA)).isEqualTo(1L);
    }

    @Test
    @DisplayName("X24-3 같은 유형을 두 정비소가 따로 저장할 수 있고(UNIQUE는 정비소별), 번호와 본문이 서로 섞이지 않는다")
    void bothShopsSaveIndependently() {
        service.save(shopA, ownerA, "CYCLE", A_BODY, 0);
        service.save(shopB, ownerB, "CYCLE", B_BODY, 0);
        service.save(shopA, ownerA, "CYCLE", "[A정비소 전용] {차량목록} 수정", 0); // A만 version 1

        MessageTemplateItem a = service.list(shopA).items().get(0);
        MessageTemplateItem b = service.list(shopB).items().get(0);
        assertThat(a.version()).isEqualTo(1);
        assertThat(a.body()).startsWith("[A정비소 전용]");
        assertThat(b.version()).isZero();
        assertThat(b.body()).isEqualTo(B_BODY);

        service.reset(shopA, "CYCLE");
        assertThat(service.list(shopA).items().get(0).isDefault()).isTrue();
        assertThat(service.list(shopB).items().get(0).body()).isEqualTo(B_BODY); // B는 그대로
    }

    @Test
    @DisplayName("X24-4 고친 계정(updated_by_staff_id)은 저장한 정비소의 토큰 계정이다")
    void updatedBy_isTheCallersStaff() {
        service.save(shopA, ownerA, "CYCLE", A_BODY, 0);
        service.save(shopB, ownerB, "CYCLE", B_BODY, 0);

        assertThat(jdbc.queryForObject("SELECT updated_by_staff_id FROM message_template WHERE shop_id = ?", Long.class, shopA))
            .isEqualTo(ownerA);
        assertThat(jdbc.queryForObject("SELECT updated_by_staff_id FROM message_template WHERE shop_id = ?", Long.class, shopB))
            .isEqualTo(ownerB);
    }

    private long insertShop(String name, String phone) {
        jdbc.update("INSERT INTO shop (name, phone, status, created_at) VALUES (?, ?, 'ACTIVE', NOW())", name, phone);
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private long insertOwner(long shop, String loginId) {
        jdbc.update("INSERT INTO staff (shop_id, login_id, password_hash, name, role, created_at) VALUES (?, ?, 'x', '시험사장', 'OWNER', NOW())",
            shop, loginId);
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }
}
