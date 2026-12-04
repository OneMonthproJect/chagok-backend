package com.wanted.chagok.screen.target.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.wanted.chagok.domain.contact.api.MessageTemplateReader;
import com.wanted.chagok.domain.shop.api.ShopReader;
import com.wanted.chagok.domain.shop.api.ShopRef;
import com.wanted.chagok.global.error.BusinessException;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** API 65 미리보기 (P2-A2): 정비소명·연락처는 실제 값, 고객·차량은 고정 예시, 수신거부 줄이 맨 끝에 붙는다. 저장하지 않는다. DB 없음. */
class MessageTemplatePreviewServiceTest {

    private static final long SHOP = 3L;

    private final MessageTemplateReader templateReader = mock(MessageTemplateReader.class);
    private final ShopReader shopReader = mock(ShopReader.class);
    private final MessageTemplatePreviewService service = new MessageTemplatePreviewService(templateReader, shopReader);

    @Test
    @DisplayName("본문의 변수 4개를 채우고(정비소명·연락처는 실제, 고객·차량은 예시) 수신거부 줄을 맨 끝에 붙인다")
    void preview() {
        when(templateReader.validateBody("CYCLE", "{정비소명} {고객명}\n{차량목록}\n{정비소연락처}")).thenReturn("{정비소명} {고객명}\n{차량목록}\n{정비소연락처}");
        when(shopReader.findById(SHOP)).thenReturn(Optional.of(new ShopRef(SHOP, "차곡카센터", "02-1234-5678", false, true)));

        String text = service.preview(SHOP, "CYCLE", "{정비소명} {고객명}\n{차량목록}\n{정비소연락처}").text();

        assertThat(text).startsWith("차곡카센터 홍길동\n\n12가3456\n- 엔진오일: 정비 시기가 되었습니다")
            .contains("- 타이어: 정비 시기가 다가오고 있습니다")
            .endsWith("02-1234-5678\n\n수신을 원하지 않으시면 02-1234-5678로 알려 주세요");
    }

    @Test
    @DisplayName("본문 규칙을 어기면 저장(63)과 같은 400이 나가고 정비소 조회도 하지 않는다")
    void invalidBody() {
        when(templateReader.validateBody(any(), any())).thenThrow(BusinessException.invalidField("body", "x"));

        assertThatThrownBy(() -> service.preview(SHOP, "CYCLE", "안녕")).isInstanceOf(BusinessException.class);
        verify(shopReader, never()).findById(SHOP);
    }
}
