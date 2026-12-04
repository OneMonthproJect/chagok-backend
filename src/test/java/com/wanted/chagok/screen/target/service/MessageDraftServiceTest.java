package com.wanted.chagok.screen.target.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.wanted.chagok.domain.contact.api.MessageTemplateReader;
import com.wanted.chagok.domain.contact.api.MessageTemplateVariables;
import com.wanted.chagok.domain.customer.api.CustomerReader;
import com.wanted.chagok.domain.customer.api.CustomerRef;
import com.wanted.chagok.domain.cycle.api.ItemStatus;
import com.wanted.chagok.domain.shop.api.ShopReader;
import com.wanted.chagok.domain.shop.api.ShopRef;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.screen.target.dto.MessageDraftResponse;
import com.wanted.chagok.screen.target.dto.TargetListResponse;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * API 28 문자 초안 조립 (08 28번, 04 F-CON-01, X): 동의 고객만, 아니면 404. 대상 항목은 API 14와 같은 {@code TargetService}를 쓰고,
 * 고객 연락처는 전체 번호다. 가짜 reader로 DB 없이 본다. 실제 표·격리는 {@code ContactDbTest}가 본다.
 */
class MessageDraftServiceTest {

    private static final long SHOP = 3L;
    private static final long CUSTOMER = 40L;

    private final CustomerReader customerReader = mock(CustomerReader.class);
    private final ShopReader shopReader = mock(ShopReader.class);
    private final TargetService targetService = mock(TargetService.class);
    private final MessageTemplateReader templateReader = mock(MessageTemplateReader.class);
    private final MessageDraftService service = new MessageDraftService(customerReader, shopReader, targetService,
        templateReader);

    {
        when(templateReader.getCycleBodyOrDefault(SHOP)).thenReturn(MessageTemplateVariables.DEFAULT_CYCLE_BODY);
    }

    private static CustomerRef customer(boolean consent) {
        return new CustomerRef(CUSTOMER, "김민수", "010-0000-0001", consent, List.of(), 0);
    }

    private static TargetListResponse.Item target(long customerId, long vehicleId, String plate) {
        return new TargetListResponse.Item(customerId, "고객", "masked", vehicleId, plate,
            List.of(new TargetListResponse.TargetItem(1L, "엔진오일", ItemStatus.DUE, LocalDate.of(2026, 11, 14),
                LocalDate.of(2026, 5, 14), null, null)), null, null);
    }

    private void targets(TargetListResponse.Item... items) {
        when(targetService.getTargets(SHOP)).thenReturn(new TargetListResponse(LocalDate.of(2026, 11, 24), List.of(items)));
    }

    @Test
    @DisplayName("동의 고객: 응답은 {customerId, phone(전체), text}, 정비소명·연락처는 shop.api, 그 고객의 차량 줄만 문자에 들어간다")
    void builds() {
        when(customerReader.getOwnedCustomer(SHOP, CUSTOMER)).thenReturn(customer(true));
        when(shopReader.findById(SHOP)).thenReturn(Optional.of(new ShopRef(SHOP, "차곡카센터", "02-1234-5678", false, true)));
        targets(target(CUSTOMER, 1, "12가0001"), target(999, 2, "99나9999"));

        MessageDraftResponse response = service.draft(SHOP, CUSTOMER);

        assertThat(response.customerId()).isEqualTo(CUSTOMER);
        assertThat(response.phone()).isEqualTo("010-0000-0001"); // 발송용이라 마스킹하지 않은 전체 번호
        assertThat(response.text()).contains("[차곡카센터]", "김민수님", "12가0001", "엔진오일", "문의: 02-1234-5678")
            .endsWith("수신을 원하지 않으시면 02-1234-5678로 알려 주세요");
        assertThat(response.text()).doesNotContain("99나9999"); // 다른 고객의 차량은 섞이지 않는다
    }

    @Test
    @DisplayName("동의하지 않은 고객 → 404 NOT_FOUND, 대상 조립·정비소 조회 없음")
    void notConsented() {
        when(customerReader.getOwnedCustomer(SHOP, CUSTOMER)).thenReturn(customer(false));

        assertThatThrownBy(() -> service.draft(SHOP, CUSTOMER)).isInstanceOfSatisfying(BusinessException.class,
            e -> assertThat(e.code()).isEqualTo(ErrorCode.NOT_FOUND));

        verify(targetService, never()).getTargets(SHOP);
    }

    @Test
    @DisplayName("다른 정비소·없는 고객 → customer의 404가 그대로 나간다 (X)")
    void otherShopsCustomer() {
        when(customerReader.getOwnedCustomer(SHOP, CUSTOMER)).thenThrow(new BusinessException(ErrorCode.NOT_FOUND));

        assertThatThrownBy(() -> service.draft(SHOP, CUSTOMER)).isInstanceOfSatisfying(BusinessException.class,
            e -> assertThat(e.code()).isEqualTo(ErrorCode.NOT_FOUND));
    }

    @Test
    @DisplayName("동의했어도 도래·임박 항목이 없는 고객(대상이 아님)은 안내할 내용이 없어 404")
    void notATarget() {
        when(customerReader.getOwnedCustomer(SHOP, CUSTOMER)).thenReturn(customer(true));
        targets(target(999, 2, "99나9999"));

        assertThatThrownBy(() -> service.draft(SHOP, CUSTOMER)).isInstanceOfSatisfying(BusinessException.class,
            e -> assertThat(e.code()).isEqualTo(ErrorCode.NOT_FOUND));

        verify(shopReader, never()).findById(SHOP);
    }

    @Test
    @DisplayName("저장된 템플릿 본문이 있으면 그 본문으로 만들고(변수 치환), 수신거부 줄은 맨 끝에 서버가 붙인다 (P2-A2)")
    void usesTheStoredBody() {
        when(customerReader.getOwnedCustomer(SHOP, CUSTOMER)).thenReturn(customer(true));
        when(shopReader.findById(SHOP)).thenReturn(Optional.of(new ShopRef(SHOP, "차곡카센터", "02-1234-5678", false, true)));
        when(templateReader.getCycleBodyOrDefault(SHOP)).thenReturn("{고객명}님, {정비소명}입니다.\n{차량목록}");
        targets(target(CUSTOMER, 1, "12가0001"));

        String text = service.draft(SHOP, CUSTOMER).text();

        assertThat(text).startsWith("김민수님, 차곡카센터입니다.\n\n12가0001")
            .endsWith("\n\n수신을 원하지 않으시면 02-1234-5678로 알려 주세요");
    }
}
