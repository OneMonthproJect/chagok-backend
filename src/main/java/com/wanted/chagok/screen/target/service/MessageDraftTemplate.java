package com.wanted.chagok.screen.target.service;

import com.wanted.chagok.domain.cycle.api.ItemStatus;
import com.wanted.chagok.screen.target.dto.TargetListResponse;
import java.util.Comparator;
import java.util.List;

/**
 * 문자 초안의 고정 템플릿 1종 (04 F-CON-01). 문장은 이 한 곳에만 있다. 정비 시기 안내만 담고 홍보 문구는 없다. 끝에는 수신거부
 * 안내 한 줄이 항상 붙는다(D-81, 정보통신망법 제50조 ③·④, 05 POL-115).
 *
 * <p>변수: 정비소명·고객명·차량번호·항목·상태·마지막 기록일·정비소 연락처. 고객 한 명당 문자 하나이므로 여러 차량·항목을 묶고
 * <b>도래가 먼저</b>다 — 차량은 호출하는 쪽(API 14와 같은 순서: 도래가 있는 차량 먼저)이 정해 넘기고, 한 차량 안의 항목은 도래 항목을
 * 앞에 두되 같은 상태끼리는 받은 순서(항목 {@code sortOrder})를 지킨다. 상태·날짜는 이미 {@code cycle}이 판정해 넘긴 값을 그대로 쓰고
 * 여기서 다시 계산하지 않는다.
 *
 * <p>문구는 04에 글자 그대로 정해진 것이 아니라 변수와 고정 문장(수신거부 안내)만 정해져 있어 이 템플릿의 표현이 제안값이다.
 */
final class MessageDraftTemplate {

    private static final String DUE_TEXT = "정비 시기가 되었습니다";
    private static final String SOON_TEXT = "정비 시기가 다가오고 있습니다";

    private MessageDraftTemplate() {
    }

    /**
     * @param shopName     정비소명
     * @param shopPhone    정비소 연락처 (문의와 수신거부 안내에 쓴다)
     * @param customerName 고객명
     * @param vehicles     그 고객의 대상 차량 줄(API 14의 줄, 항목이 하나 이상 있다). 도래 차량이 앞
     */
    static String build(String shopName, String shopPhone, String customerName, List<TargetListResponse.Item> vehicles) {
        StringBuilder text = new StringBuilder();
        text.append('[').append(shopName).append("] ").append(customerName).append("님, 안녕하세요.\n");
        text.append("차량 정비 시기를 안내드립니다.\n");
        for (TargetListResponse.Item vehicle : vehicles) {
            text.append('\n').append(vehicle.plateNumber()).append('\n');
            vehicle.targetItems().stream()
                .sorted(Comparator.comparing((TargetListResponse.TargetItem item) -> item.status() != ItemStatus.DUE))
                .forEach(item -> text.append("- ").append(item.name()).append(": ").append(statusText(item.status()))
                    .append(" (마지막 기록일 ").append(item.baseDate()).append(")\n"));
        }
        text.append("\n문의: ").append(shopPhone).append('\n');
        text.append("\n수신을 원하지 않으시면 ").append(shopPhone).append("로 알려 주세요");
        return text.toString();
    }

    private static String statusText(ItemStatus status) {
        return status == ItemStatus.DUE ? DUE_TEXT : SOON_TEXT;
    }
}
