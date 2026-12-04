package com.wanted.chagok.domain.shop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.wanted.chagok.domain.shop.dto.ShopInfoResponse;
import com.wanted.chagok.domain.shop.dto.ShopInfoUpdateRequest;
import com.wanted.chagok.domain.shop.dto.ShopListItem;
import com.wanted.chagok.domain.shop.dto.ShopStatusResponse;
import com.wanted.chagok.domain.shop.entity.Shop;
import com.wanted.chagok.domain.shop.repository.ShopRepository;
import com.wanted.chagok.domain.shop.service.ShopService;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** API 31·33·34 서비스: 확인 순서 「없음 404 → 지금 상태 409 → 저장」(08 8.1). DB 없음. */
class ShopServiceTest {

    private final ShopRepository repository = mock(ShopRepository.class);
    private final ShopService service = new ShopService(repository, null);

    private Shop shop(long id, String name, String status) {
        try {
            var ctor = Shop.class.getDeclaredConstructor();
            ctor.setAccessible(true);
            Shop shop = ctor.newInstance();
            ReflectionTestUtils.setField(shop, "id", id);
            ReflectionTestUtils.setField(shop, "name", name);
            ReflectionTestUtils.setField(shop, "phone", "02-000-0000");
            ReflectionTestUtils.setField(shop, "status", status);
            ReflectionTestUtils.setField(shop, "createdAt", LocalDateTime.of(2026, 11, 1, 9, 0));
            return shop;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    @DisplayName("31: 정지한 정비소도 목록에 나오고 shopId 순서를 지킨다")
    void listIncludesSuspended() {
        when(repository.findAllByOrderByIdAsc()).thenReturn(List.of(shop(1, "차곡카센터", "ACTIVE"), shop(3, "새길카센터", "SUSPENDED")));

        List<ShopListItem> items = service.findAll();

        assertThat(items).extracting(ShopListItem::shopId).containsExactly(1L, 3L);
        assertThat(items.get(1).status()).isEqualTo("SUSPENDED");
        assertThat(items.get(0).createdAt()).isEqualTo(LocalDateTime.of(2026, 11, 1, 9, 0));
    }

    @Test
    @DisplayName("31: 정비소가 없으면 빈 목록")
    void listEmpty() {
        when(repository.findAllByOrderByIdAsc()).thenReturn(List.of());
        assertThat(service.findAll()).isEmpty();
    }

    @Test
    @DisplayName("33·34: 정지 후 응답은 SUSPENDED, 재개 후 ACTIVE")
    void suspendThenResume() {
        Shop shop = shop(3, "새길카센터", "ACTIVE");
        when(repository.findById(3L)).thenReturn(Optional.of(shop));

        assertThat(service.suspend(3)).isEqualTo(new ShopStatusResponse(3, "SUSPENDED"));
        assertThat(service.resume(3)).isEqualTo(new ShopStatusResponse(3, "ACTIVE"));
    }

    @Test
    @DisplayName("33·34: 없는 정비소는 404 NOT_FOUND")
    void notFound() {
        when(repository.findById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.suspend(999))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.NOT_FOUND));
        assertThatThrownBy(() -> service.resume(999))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.NOT_FOUND));
    }

    @Test
    @DisplayName("53: 정보 조회는 { shopId, name, phone, brn, shopAddress } — V2 이전 정비소는 brn·주소가 빈 문자열")
    void findInfo() {
        Shop legacy = shop(1, "차곡카센터", "ACTIVE");
        ReflectionTestUtils.setField(legacy, "brn", "");
        ReflectionTestUtils.setField(legacy, "shopAddress", "");
        when(repository.findById(1L)).thenReturn(Optional.of(legacy));

        assertThat(service.findInfo(1)).isEqualTo(new ShopInfoResponse(1, "차곡카센터", "02-000-0000", "", ""));
    }

    @Test
    @DisplayName("54: 정보 수정 응답은 바뀐 뒤 값(사업자등록번호는 숫자만), 정지 정비소도 바뀌고 상태는 그대로")
    void updateInfo() {
        Shop shop = shop(3, "새길카센터", "SUSPENDED");
        when(repository.findById(3L)).thenReturn(Optional.of(shop));

        ShopInfoResponse response = service.updateInfo(3,
            new ShopInfoUpdateRequest("새길모터스", "02-0000-0033", "123-45-67890", "서울시 새길구 새길로 2"));

        assertThat(response).isEqualTo(new ShopInfoResponse(3, "새길모터스", "02-0000-0033", "1234567890", "서울시 새길구 새길로 2"));
        assertThat(shop.getStatus()).isEqualTo("SUSPENDED");
    }

    @Test
    @DisplayName("53·54: 없는 정비소는 404 NOT_FOUND")
    void infoNotFound() {
        when(repository.findById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.findInfo(999))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.NOT_FOUND));
        assertThatThrownBy(() -> service.updateInfo(999, new ShopInfoUpdateRequest("이름", "02-0000-0033", "1234567890", "주소")))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.NOT_FOUND));
    }

    @Test
    @DisplayName("33·34: 이미 그 상태면 409 INVALID_STATUS_TRANSITION")
    void alreadyInState() {
        when(repository.findById(1L)).thenReturn(Optional.of(shop(1, "차곡카센터", "ACTIVE")));
        when(repository.findById(2L)).thenReturn(Optional.of(shop(2, "바른카센터", "SUSPENDED")));

        assertThatThrownBy(() -> service.resume(1))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_STATUS_TRANSITION));
        assertThatThrownBy(() -> service.suspend(2))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_STATUS_TRANSITION));
    }
}
