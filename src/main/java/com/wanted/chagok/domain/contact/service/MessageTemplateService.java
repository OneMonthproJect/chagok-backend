package com.wanted.chagok.domain.contact.service;

import com.wanted.chagok.domain.contact.api.MessageTemplateReader;
import com.wanted.chagok.domain.contact.api.MessageTemplateVariables;
import com.wanted.chagok.domain.contact.dto.MessageTemplateItem;
import com.wanted.chagok.domain.contact.dto.MessageTemplateListResponse;
import com.wanted.chagok.domain.contact.dto.MessageTemplateListResponse.Variable;
import com.wanted.chagok.domain.contact.entity.MessageTemplate;
import com.wanted.chagok.domain.contact.entity.MessageTemplateType;
import com.wanted.chagok.domain.contact.repository.MessageTemplateRepository;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import java.util.Arrays;
import java.util.List;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * API 62~64 문자 템플릿 조회·저장·기본으로 되돌리기와 API 28이 읽는 본문 (P2-A2). 사장 전용 여부는 {@code SecurityConfig}가
 * 본다(API 28을 위한 {@link MessageTemplateReader}는 사장·정비사 모두 쓴다). 정비소는 토큰의 값이고 모든 조회에 {@code shopId}가 들어간다.
 * 본문은 로그·오류 메시지에 남기지 않는다(POL-46).
 */
@Service
public class MessageTemplateService implements MessageTemplateReader {

    private static final String FIRST_SAVE_CONSTRAINT = "uk_message_template_shop_id_type";
    private static final List<Variable> VARIABLES = List.of(
        new Variable(MessageTemplateVariables.SHOP_NAME, "정비소명"),
        new Variable(MessageTemplateVariables.CUSTOMER_NAME, "고객명"),
        new Variable(MessageTemplateVariables.SHOP_PHONE, "정비소 연락처"),
        new Variable(MessageTemplateVariables.VEHICLE_LIST, "차량 목록(차량번호·항목·상태·마지막 기록일)"));

    private final MessageTemplateRepository repository;

    public MessageTemplateService(MessageTemplateRepository repository) {
        this.repository = repository;
    }

    /** API 62. 유형마다 한 줄, 행이 없으면 기본 문장. */
    @Transactional(readOnly = true)
    public MessageTemplateListResponse list(long shopId) {
        List<MessageTemplateItem> items = Arrays.stream(MessageTemplateType.values())
            .map(type -> repository.findByShopIdAndType(shopId, type)
                .map(MessageTemplateService::toItem)
                .orElseGet(() -> defaultItem(type)))
            .toList();
        return new MessageTemplateListResponse(VARIABLES, items);
    }

    /**
     * API 63. 순서: 유형(400) → 본문(400) → {@code version}(409). 행이 없으면 {@code version = 0}으로 첫 저장이고, 두 건이 동시에
     * 첫 저장을 하면 UNIQUE(정비소, 유형) 위반을 409로 바꾼다(08 M1 결정 A의 허용된 예외, 이 제약만).
     */
    @Transactional
    public MessageTemplateItem save(long shopId, long staffId, String typeValue, String rawBody, int version) {
        MessageTemplateType type = MessageTemplateType.from(typeValue);
        String body = MessageTemplateBody.validate(rawBody);
        MessageTemplate existing = repository.findByShopIdAndType(shopId, type).orElse(null);
        if (existing == null) {
            if (version != 0) {
                throw new BusinessException(ErrorCode.CONCURRENT_MODIFICATION);
            }
            try {
                return toItem(repository.saveAndFlush(MessageTemplate.create(shopId, type, body, staffId)));
            } catch (DataIntegrityViolationException e) {
                if (isFirstSaveRace(e)) {
                    throw new BusinessException(ErrorCode.CONCURRENT_MODIFICATION);
                }
                throw e;
            }
        }
        existing.requireVersion(version);
        existing.change(body, staffId);
        return toItem(repository.saveAndFlush(existing)); // 읽은 뒤 저장 사이의 충돌은 @Version이 잡아 409
    }

    /** API 64. 행을 지워 기본 문장으로 되돌린다. 이미 기본이어도 같은 응답(멱등). */
    @Transactional
    public MessageTemplateItem reset(long shopId, String typeValue) {
        MessageTemplateType type = MessageTemplateType.from(typeValue);
        repository.deleteByShopIdAndType(shopId, type);
        return defaultItem(type);
    }

    @Override
    @Transactional(readOnly = true)
    public String getCycleBodyOrDefault(long shopId) {
        return repository.findByShopIdAndType(shopId, MessageTemplateType.CYCLE)
            .map(MessageTemplate::getBody)
            .orElse(MessageTemplateVariables.DEFAULT_CYCLE_BODY);
    }

    @Override
    public String validateBody(String typeValue, String rawBody) {
        MessageTemplateType.from(typeValue);
        return MessageTemplateBody.validate(rawBody);
    }

    private static boolean isFirstSaveRace(DataIntegrityViolationException e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            String message = cause.getMessage();
            if (message != null && message.contains(FIRST_SAVE_CONSTRAINT)) {
                return true;
            }
        }
        return false;
    }

    private static MessageTemplateItem toItem(MessageTemplate template) {
        return new MessageTemplateItem(template.getType().name(), template.getBody(), false, template.getVersion(),
            template.getUpdatedAt());
    }

    private static MessageTemplateItem defaultItem(MessageTemplateType type) {
        return new MessageTemplateItem(type.name(), MessageTemplateVariables.DEFAULT_CYCLE_BODY, true, 0, null);
    }
}
