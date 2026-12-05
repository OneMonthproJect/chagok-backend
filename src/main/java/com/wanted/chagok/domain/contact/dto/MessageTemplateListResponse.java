package com.wanted.chagok.domain.contact.dto;

import java.util.List;

/** API 62 응답: 쓸 수 있는 변수와 유형별 템플릿 한 줄. */
public record MessageTemplateListResponse(List<Variable> variables, List<MessageTemplateItem> items) {

    /** @param key 본문에 쓰는 글자 그대로({@code {고객명}}), label 화면에 보여 주는 이름 */
    public record Variable(String key, String label) {
    }
}
