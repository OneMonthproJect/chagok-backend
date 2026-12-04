package com.wanted.chagok.screen.target.service;

import com.wanted.chagok.domain.contact.api.MessageTemplateReader;
import com.wanted.chagok.domain.cycle.api.ItemStatus;
import com.wanted.chagok.domain.shop.api.ShopReader;
import com.wanted.chagok.domain.shop.api.ShopRef;
import com.wanted.chagok.screen.target.dto.MessageTemplatePreviewResponse;
import com.wanted.chagok.screen.target.dto.TargetListResponse;
import java.time.LocalDate;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * API 65 문자 템플릿 미리보기 (P2-A2). 저장하지 않는다. 정비소명·연락처는 shop의 {@code api}로 읽어야 해서 {@code domain/contact}가
 * 아니라 여기({@code screen})에 있다(contact는 shop에 의존하지 않는다, CONVENTIONS 3장). 치환은 실제 문자 초안(28)과 같은
 * {@link MessageDraftTemplate}이 하므로 화면에 같은 치환 코드를 또 만들지 않는다. 고객·차량은 고정 예시이고 본문은 남기지 않는다(POL-46).
 */
@Service
@Transactional(readOnly = true)
public class MessageTemplatePreviewService {

    private static final String SAMPLE_CUSTOMER = "홍길동";
    private static final LocalDate SAMPLE_BASE_DATE = LocalDate.of(2026, 1, 15);

    private final MessageTemplateReader templateReader;
    private final ShopReader shopReader;

    public MessageTemplatePreviewService(MessageTemplateReader templateReader, ShopReader shopReader) {
        this.templateReader = templateReader;
        this.shopReader = shopReader;
    }

    public MessageTemplatePreviewResponse preview(long shopId, String type, String rawBody) {
        String body = templateReader.validateBody(type, rawBody); // 유형·본문 400은 저장(63)과 같은 기준
        // 정비소는 토큰의 소속이라 항상 있다. 없으면 데이터가 깨진 서버 오류(500)로 드러낸다
        ShopRef shop = shopReader.findById(shopId)
            .orElseThrow(() -> new IllegalStateException("정비소 " + shopId + "를 찾을 수 없다"));
        return new MessageTemplatePreviewResponse(
            MessageDraftTemplate.build(body, shop.name(), shop.phone(), SAMPLE_CUSTOMER, sampleVehicles()));
    }

    private static List<TargetListResponse.Item> sampleVehicles() {
        return List.of(new TargetListResponse.Item(0, SAMPLE_CUSTOMER, "", 0, "12가3456", List.of(
            new TargetListResponse.TargetItem(0, "엔진오일", ItemStatus.DUE, SAMPLE_BASE_DATE.plusMonths(6),
                SAMPLE_BASE_DATE, null, null),
            new TargetListResponse.TargetItem(0, "타이어", ItemStatus.SOON, SAMPLE_BASE_DATE.plusMonths(12),
                SAMPLE_BASE_DATE, null, null)), null, null));
    }
}
