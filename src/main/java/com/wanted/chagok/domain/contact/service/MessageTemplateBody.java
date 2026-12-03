package com.wanted.chagok.domain.contact.service;

import com.wanted.chagok.domain.contact.api.MessageTemplateVariables;
import com.wanted.chagok.global.error.BusinessException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 템플릿 본문 규칙 (P2-A2 계약 ⑥): 앞뒤 공백을 뺀 뒤 1~500자, {@code {차량목록}} 필수, 정해진 4개 밖의 중괄호 변수 금지.
 * 어긴 곳은 400 {@code INVALID_INPUT}, {@code fieldErrors[].field = body}다. 사유 문장에는 사장이 쓴 본문을 담지 않는다(POL-46).
 */
final class MessageTemplateBody {

    static final int MAX_LENGTH = 500;
    private static final Pattern VARIABLE = Pattern.compile("\\{[^{}]*}");

    private MessageTemplateBody() {
    }

    /** @return 앞뒤 공백을 뺀 본문 */
    static String validate(String raw) {
        String body = raw == null ? "" : raw.strip();
        if (body.isEmpty() || body.length() > MAX_LENGTH) {
            throw BusinessException.invalidField("body", "1자 이상 " + MAX_LENGTH + "자 이하로 입력해 주세요.");
        }
        Matcher matcher = VARIABLE.matcher(body);
        while (matcher.find()) {
            if (!MessageTemplateVariables.ALL.contains(matcher.group())) {
                throw BusinessException.invalidField("body", "사용할 수 없는 변수가 있습니다.");
            }
        }
        if (!body.contains(MessageTemplateVariables.VEHICLE_LIST)) {
            throw BusinessException.invalidField("body", MessageTemplateVariables.VEHICLE_LIST + "는 꼭 들어가야 합니다.");
        }
        return body;
    }
}
