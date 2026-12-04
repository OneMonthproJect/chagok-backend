package com.wanted.chagok.domain.contact;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.wanted.chagok.domain.contact.api.MessageTemplateVariables;
import com.wanted.chagok.domain.contact.dto.MessageTemplateItem;
import com.wanted.chagok.domain.contact.entity.MessageTemplate;
import com.wanted.chagok.domain.contact.entity.MessageTemplateType;
import com.wanted.chagok.domain.contact.repository.MessageTemplateRepository;
import com.wanted.chagok.domain.contact.service.MessageTemplateService;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * API 62~64와 API 28이 읽는 본문 (P2-A2 계약 ⑥~⑧). Repository는 가짜(DB 없음). 격리 X24와 첫 저장 경합의 실제 UNIQUE 위반은
 * DB 시험(마이그레이션 뒤)에서 본다.
 */
class MessageTemplateServiceTest {

    private static final long SHOP = 3L;
    private static final long STAFF = 7L;
    private static final String VALID = "{고객명}님\n{차량목록}";

    private final MessageTemplateRepository repository = mock(MessageTemplateRepository.class);
    private final MessageTemplateService service = new MessageTemplateService(repository);

    /** JPA가 저장 때 하는 일(version을 0으로 시작)을 가짜 Repository에서 흉내 낸다. */
    private static MessageTemplate saved(MessageTemplate template) {
        ReflectionTestUtils.setField(template, "version", 0);
        return template;
    }

    private void rowExists(String body) {
        when(repository.findByShopIdAndType(SHOP, MessageTemplateType.CYCLE))
            .thenReturn(Optional.of(saved(MessageTemplate.create(SHOP, MessageTemplateType.CYCLE, body, STAFF))));
    }

    private static void assertInvalid(Runnable call, String field) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(BusinessException.class, e -> {
            assertThat(e.code()).isEqualTo(ErrorCode.INVALID_INPUT);
            assertThat(e.fieldErrors()).extracting("field").containsExactly(field);
        });
    }

    @Test
    @DisplayName("62: 행이 없으면 기본 문장·isDefault=true·version=0·updatedAt 없음, 변수 4개 안내")
    void listDefault() {
        when(repository.findByShopIdAndType(SHOP, MessageTemplateType.CYCLE)).thenReturn(Optional.empty());

        var response = service.list(SHOP);

        assertThat(response.variables()).extracting("key").containsExactly("{정비소명}", "{고객명}", "{정비소연락처}", "{차량목록}");
        assertThat(response.items()).singleElement().satisfies(item -> {
            assertThat(item.type()).isEqualTo("CYCLE");
            assertThat(item.body()).isEqualTo(MessageTemplateVariables.DEFAULT_CYCLE_BODY);
            assertThat(item.isDefault()).isTrue();
            assertThat(item.version()).isZero();
            assertThat(item.updatedAt()).isNull();
        });
    }

    @Test
    @DisplayName("63: 행이 없고 version=0이면 첫 저장 — 앞뒤 공백을 뺀 본문을 저장한다")
    void firstSave() {
        when(repository.findByShopIdAndType(SHOP, MessageTemplateType.CYCLE)).thenReturn(Optional.empty());
        when(repository.saveAndFlush(any(MessageTemplate.class))).thenAnswer(call -> saved(call.getArgument(0)));

        MessageTemplateItem item = service.save(SHOP, STAFF, "CYCLE", "  " + VALID + "\n ", 0);

        assertThat(item.body()).isEqualTo(VALID);
        assertThat(item.isDefault()).isFalse();
    }

    @Test
    @DisplayName("63: 행이 없는데 version이 0이 아니면 409 (이미 지워진 템플릿을 고치려는 화면)")
    void firstSaveWithWrongVersion() {
        when(repository.findByShopIdAndType(SHOP, MessageTemplateType.CYCLE)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.save(SHOP, STAFF, "CYCLE", VALID, 2)).isInstanceOfSatisfying(
            BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.CONCURRENT_MODIFICATION));
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("63: 첫 저장 경합의 UNIQUE(정비소, 유형) 위반은 409, 다른 제약 위반은 그대로 던진다(500)")
    void firstSaveRace() {
        when(repository.findByShopIdAndType(SHOP, MessageTemplateType.CYCLE)).thenReturn(Optional.empty());
        when(repository.saveAndFlush(any(MessageTemplate.class))).thenThrow(new DataIntegrityViolationException("x",
            new RuntimeException("Duplicate entry for key message_template.uk_message_template_shop_id_type")));

        assertThatThrownBy(() -> service.save(SHOP, STAFF, "CYCLE", VALID, 0)).isInstanceOfSatisfying(
            BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.CONCURRENT_MODIFICATION));

        when(repository.saveAndFlush(any(MessageTemplate.class))).thenThrow(new DataIntegrityViolationException("x",
            new RuntimeException("Cannot add or update a child row: fk_message_template_shop")));
        assertThatThrownBy(() -> service.save(SHOP, STAFF, "CYCLE", VALID, 0))
            .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("63: 행이 있으면 version이 달라야 409, 같으면 저장")
    void versionCheck() {
        rowExists(VALID);

        assertThatThrownBy(() -> service.save(SHOP, STAFF, "CYCLE", "{차량목록}", 5)).isInstanceOfSatisfying(
            BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.CONCURRENT_MODIFICATION));

        when(repository.saveAndFlush(any(MessageTemplate.class))).thenAnswer(call -> saved(call.getArgument(0)));
        assertThat(service.save(SHOP, STAFF, "CYCLE", "{차량목록}", 0).body()).isEqualTo("{차량목록}");
    }

    @Test
    @DisplayName("63 본문 규칙: 비었거나 500자 초과·{차량목록} 없음·모르는 변수는 400 body, type 밖의 값은 400 type")
    void bodyRules() {
        assertInvalid(() -> service.save(SHOP, STAFF, "CYCLE", "   ", 0), "body");
        assertInvalid(() -> service.save(SHOP, STAFF, "CYCLE", "{차량목록}" + "가".repeat(495), 0), "body"); // 501자
        assertInvalid(() -> service.save(SHOP, STAFF, "CYCLE", "안녕하세요", 0), "body");
        assertInvalid(() -> service.save(SHOP, STAFF, "CYCLE", "{차량목록} {전화번호}", 0), "body");
        assertInvalid(() -> service.save(SHOP, STAFF, "CYCLE", "{차량목록} {}", 0), "body");
        assertInvalid(() -> service.save(SHOP, STAFF, "BIRTHDAY", VALID, 0), "type");
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("63 경계: 정확히 500자는 통과")
    void exactlyFiveHundred() {
        when(repository.findByShopIdAndType(SHOP, MessageTemplateType.CYCLE)).thenReturn(Optional.empty());
        when(repository.saveAndFlush(any(MessageTemplate.class))).thenAnswer(call -> saved(call.getArgument(0)));

        String body = "{차량목록}" + "가".repeat(494);

        assertThat(service.save(SHOP, STAFF, "CYCLE", body, 0).body()).hasSize(500);
    }

    @Test
    @DisplayName("400 사유에는 사장이 쓴 본문이 들어 있지 않다 (POL-46)")
    void errorDoesNotEchoTheBody() {
        assertThatThrownBy(() -> service.save(SHOP, STAFF, "CYCLE", "비밀문구 {모르는변수}", 0))
            .isInstanceOfSatisfying(BusinessException.class, e -> {
                assertThat(String.valueOf(e.getMessage())).doesNotContain("비밀문구", "모르는변수");
                assertThat(e.fieldErrors().toString()).doesNotContain("비밀문구", "모르는변수");
            });
    }

    @Test
    @DisplayName("64: type 밖의 값은 400, 그 외에는 지우고 기본 문장(version=0)을 돌려준다. 이미 기본이어도 같은 응답")
    void reset() {
        assertInvalid(() -> service.reset(SHOP, "BIRTHDAY"), "type");

        MessageTemplateItem item = service.reset(SHOP, "CYCLE");

        verify(repository).deleteByShopIdAndType(SHOP, MessageTemplateType.CYCLE); // shopId는 토큰의 값
        assertThat(item.isDefault()).isTrue();
        assertThat(item.version()).isZero();
        assertThat(item.body()).isEqualTo(MessageTemplateVariables.DEFAULT_CYCLE_BODY);
    }

    @Test
    @DisplayName("28이 읽는 본문: 행이 있으면 그 본문, 없으면 기본 본문")
    void readerBody() {
        when(repository.findByShopIdAndType(SHOP, MessageTemplateType.CYCLE)).thenReturn(Optional.empty());
        assertThat(service.getCycleBodyOrDefault(SHOP)).isEqualTo(MessageTemplateVariables.DEFAULT_CYCLE_BODY);

        rowExists(VALID);
        assertThat(service.getCycleBodyOrDefault(SHOP)).isEqualTo(VALID);
    }

    @Test
    @DisplayName("기본 본문은 규칙을 통과한다(저장·미리보기와 같은 기준)")
    void defaultBodyIsValid() {
        assertThat(service.validateBody("CYCLE", MessageTemplateVariables.DEFAULT_CYCLE_BODY))
            .isEqualTo(MessageTemplateVariables.DEFAULT_CYCLE_BODY);
    }
}
