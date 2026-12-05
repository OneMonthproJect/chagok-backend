package com.wanted.chagok.domain.contact.entity;

import com.wanted.chagok.global.error.BusinessException;

/** 문자 템플릿 유형. 지금은 주기 도래·임박 안내(API 28) 하나다(P2-A2, A1 제외). 유형이 늘면 값과 DB CHECK를 함께 더한다. */
public enum MessageTemplateType {
    CYCLE;

    /** 경로·본문의 {@code type} 값. 이 밖의 값은 모든 템플릿 API에서 400 {@code INVALID_INPUT}이다. */
    public static MessageTemplateType from(String value) {
        for (MessageTemplateType type : values()) {
            if (type.name().equals(value)) {
                return type;
            }
        }
        throw BusinessException.invalidField("type", "지원하지 않는 유형입니다.");
    }
}
