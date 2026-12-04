package com.wanted.chagok.screen.target.service;

import com.wanted.chagok.domain.contact.api.MessageTemplateReader;
import com.wanted.chagok.domain.customer.api.CustomerReader;
import com.wanted.chagok.domain.customer.api.CustomerRef;
import com.wanted.chagok.domain.shop.api.ShopReader;
import com.wanted.chagok.domain.shop.api.ShopRef;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.screen.target.dto.MessageDraftResponse;
import com.wanted.chagok.screen.target.dto.TargetListResponse;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * API 28 문자 초안 조립 (08 28번, 04 F-CON-01, chagok-docs#263 결정 (a)). 저장하지 않고 다른 도메인의 {@code api}를 읽어 한 응답으로
 * 만든다(CONVENTIONS 5장). 대상 항목은 API 14와 같은 {@link TargetService}를 써서 판정을 다시 하지 않는다 — 문자에 적히는 항목·상태·
 * 마지막 기록일이 화면의 대상 목록과 어긋나지 않게 하려는 것이다.
 *
 * <p>고객 한 명당 문자 하나다. <b>동의 고객만</b> 만들고, 아니면 404다(없는 고객·다른 정비소 고객과 같은 응답이라 남의 고객인지
 * 드러나지 않는다). 동의했어도 도래·임박 항목이 없는 고객(대상이 아님)은 안내할 내용이 없어 같은 404다. 차곡은 문자를 보내지 않는다.
 */
@Service
@Transactional(readOnly = true)
public class MessageDraftService {

    private final CustomerReader customerReader;
    private final ShopReader shopReader;
    private final TargetService targetService;
    private final MessageTemplateReader templateReader;

    public MessageDraftService(CustomerReader customerReader, ShopReader shopReader, TargetService targetService,
                               MessageTemplateReader templateReader) {
        this.customerReader = customerReader;
        this.shopReader = shopReader;
        this.targetService = targetService;
        this.templateReader = templateReader;
    }

    // LIMIT: 대상 목록(14) 전체를 만든 뒤 그 고객 줄만 쓴다(정비소당 차량 수백 대 이하 가정, 14와 같다) / 느려지면 고객 한 명의 차량만 조립하는 경로를 만든다
    public MessageDraftResponse draft(long shopId, long customerId) {
        CustomerRef customer = customerReader.getOwnedCustomer(shopId, customerId); // 소속 확인(없거나 다른 정비소면 404). 이름·전체 번호도 여기서 얻는다
        // 조기 거절이다. 최종 대상 판단은 아래 14의 목록(동의 고객의 차량만)과 같다 — 비활성·익명화 같은 조건은 그쪽에 더한다
        if (!customer.consent()) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        List<TargetListResponse.Item> vehicles = targetService.getTargets(shopId).items().stream()
            .filter(item -> item.customerId() == customerId)
            .toList();
        if (vehicles.isEmpty()) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        // 정비소는 토큰의 소속이라 항상 있다. 없으면 데이터가 깨진 서버 오류(500)로 드러낸다
        ShopRef shop = shopReader.findById(shopId)
            .orElseThrow(() -> new IllegalStateException("정비소 " + shopId + "를 찾을 수 없다"));
        return new MessageDraftResponse(customerId, customer.phone(),
            MessageDraftTemplate.build(templateReader.getCycleBodyOrDefault(shopId), shop.name(), shop.phone(),
                customer.name(), vehicles));
    }
}
