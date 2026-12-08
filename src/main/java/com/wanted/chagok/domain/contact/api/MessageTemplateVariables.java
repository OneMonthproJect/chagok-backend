package com.wanted.chagok.domain.contact.api;

import java.util.List;

/**
 * 문자 템플릿(API 62~65, 28)이 함께 쓰는 변수 이름과 기본 본문. 기본 문장은 코드의 이 한 곳에만 있다 — 저장된 행이 없는 정비소는
 * 이 문장을 그대로 쓰고(행이 없으면 기본), 기본 문장을 고치면 고치지 않은 정비소가 따라간다. 수신거부 안내 줄은 여기에 없다: 본문 밖에서
 * 서버가 항상 맨 끝에 붙이며 사장이 고칠 수 없다(D-81, POL-115).
 */
public final class MessageTemplateVariables {

    public static final String SHOP_NAME = "{정비소명}";
    public static final String CUSTOMER_NAME = "{고객명}";
    public static final String SHOP_PHONE = "{정비소연락처}";
    public static final String VEHICLE_LIST = "{차량목록}";

    /** 화면에 보여 주는 순서. 이 밖의 {…}는 본문에 쓸 수 없다. */
    public static final List<String> ALL = List.of(SHOP_NAME, CUSTOMER_NAME, SHOP_PHONE, VEHICLE_LIST);

    /** 행이 없을 때의 본문. 04 F-CON-01의 고정 문장이며 {@code MessageDraftTemplateTest}가 글자 단위로 지킨다. */
    public static final String DEFAULT_CYCLE_BODY = "[" + SHOP_NAME + "] " + CUSTOMER_NAME + "님, 안녕하세요.\n"
        + "차량 정비 시기를 안내드립니다.\n"
        + VEHICLE_LIST + "\n"
        + "문의: " + SHOP_PHONE;

    private MessageTemplateVariables() {
    }
}
