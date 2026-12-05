package com.wanted.chagok.domain.contact.api;

/**
 * contact가 다른 도메인에 주는 문자 템플릿 읽기 계약. {@code screen/target}이 문자 초안(API 28)의 본문을 만들 때 쓴다.
 * 구현은 {@code MessageTemplateService}다.
 */
public interface MessageTemplateReader {

    /**
     * 그 정비소의 주기 안내({@code CYCLE}) 본문. 저장된 행이 없으면 {@link MessageTemplateVariables#DEFAULT_CYCLE_BODY}다.
     * 수신거부 줄은 들어 있지 않다(조립하는 쪽이 붙인다).
     */
    String getCycleBodyOrDefault(long shopId);

    /**
     * 미리보기(API 65)용: 유형·본문 규칙을 저장과 같은 기준으로 확인하고 앞뒤 공백을 뺀 본문을 돌려준다. 어기면 400 INVALID_INPUT.
     * 본문은 어디에도 저장하거나 남기지 않는다.
     */
    String validateBody(String typeValue, String rawBody);
}
