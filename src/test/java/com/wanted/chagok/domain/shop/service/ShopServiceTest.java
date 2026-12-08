package com.wanted.chagok.domain.shop.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.wanted.chagok.domain.shop.dto.ShopInfoResponse;
import com.wanted.chagok.domain.shop.dto.ShopInfoUpdateRequest;
import com.wanted.chagok.domain.shop.dto.ShopListItem;
import com.wanted.chagok.domain.shop.dto.ShopStatusResponse;
import com.wanted.chagok.domain.shop.entity.Shop;
import com.wanted.chagok.domain.shop.entity.ShopChangeLog;
import com.wanted.chagok.domain.shop.repository.ShopChangeLogRepository;
import com.wanted.chagok.domain.shop.repository.ShopRepository;
import com.wanted.chagok.global.response.ApiResponse.FieldErrorDetail;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

/** API 31·32·33·34·53·54 서비스: 확인 순서 「없음 404 → 지금 상태 409 → 저장」(08 8.1), 32·54 사업자등록번호 중복·54 version·이력(D-104). DB 없음. */
class ShopServiceTest {

    private static final long ADMIN = 1L;

    private final ShopRepository repository = mock(ShopRepository.class);
    private final ShopChangeLogRepository logs = mock(ShopChangeLogRepository.class);
    private final ShopService service = new ShopService(repository, null, new BrnDuplicateCheck(repository), new ShopChangeRecorder(logs));

    private Shop shop(long id, String name, String status) {
        try {
            var ctor = Shop.class.getDeclaredConstructor();
            ctor.setAccessible(true);
            Shop shop = ctor.newInstance();
            ReflectionTestUtils.setField(shop, "id", id);
            ReflectionTestUtils.setField(shop, "name", name);
            ReflectionTestUtils.setField(shop, "phone", "02-000-0000");
            ReflectionTestUtils.setField(shop, "status", status);
            ReflectionTestUtils.setField(shop, "brn", "1234567890");
            ReflectionTestUtils.setField(shop, "shopAddress", "서울시 새길구 새길로 1");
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
    @DisplayName("53: 정보 조회는 { shopId, name, phone, brn, shopAddress, version } — V2 이전 정비소는 brn·주소가 빈 문자열")
    void findInfo() {
        Shop legacy = shop(1, "차곡카센터", "ACTIVE");
        ReflectionTestUtils.setField(legacy, "brn", "");
        ReflectionTestUtils.setField(legacy, "shopAddress", "");
        ReflectionTestUtils.setField(legacy, "profileVersion", 4);
        when(repository.findById(1L)).thenReturn(Optional.of(legacy));

        assertThat(service.findInfo(1)).isEqualTo(new ShopInfoResponse(1, "차곡카센터", "02-000-0000", "", "", 4));
    }

    @Test
    @DisplayName("54: 정보 수정 응답은 바뀐 뒤 값(사업자등록번호는 숫자만)·version +1, 정지 정비소도 바뀌고 상태는 그대로, 행을 잠가 읽음")
    void updateInfo() {
        Shop shop = shop(3, "새길카센터", "SUSPENDED");
        when(repository.findForUpdate(3L)).thenReturn(Optional.of(shop));

        ShopInfoResponse response = service.updateInfo(ADMIN, 3,
            new ShopInfoUpdateRequest("새길모터스", "02-0000-0033", "123-45-67890", "서울시 새길구 새길로 2", 0));

        assertThat(response).isEqualTo(new ShopInfoResponse(3, "새길모터스", "02-0000-0033", "1234567890", "서울시 새길구 새길로 2", 1));
        assertThat(shop.getStatus()).isEqualTo("SUSPENDED");
        verify(repository, never()).findById(anyLong());
    }

    @Test
    @DisplayName("54: 바뀐 칸만 ADMIN 이력 — 이름·주소는 값 그대로, 사업자등록번호는 「변경됨」만(번호 값 저장 안 함)")
    void updateInfoRecordsAdminLog() {
        Shop shop = shop(3, "새길카센터", "ACTIVE");
        when(repository.findForUpdate(3L)).thenReturn(Optional.of(shop));

        service.updateInfo(7L, 3, new ShopInfoUpdateRequest("새길모터스", "02-000-0000", "987-65-43210", "서울시 새길구 새길로 2", 0));

        ArgumentCaptor<ShopChangeLog> saved = ArgumentCaptor.forClass(ShopChangeLog.class);
        verify(logs, times(3)).save(saved.capture());
        assertThat(saved.getAllValues()).extracting(ShopChangeLog::getField, ShopChangeLog::getActorType, ShopChangeLog::getActorId,
                ShopChangeLog::getBeforeValue, ShopChangeLog::getAfterValue)
            .containsExactly(
                tuple("name", "ADMIN", 7L, "새길카센터", "새길모터스"),
                tuple("brn", "ADMIN", 7L, null, "변경됨"),
                tuple("shopAddress", "ADMIN", 7L, "서울시 새길구 새길로 1", "서울시 새길구 새길로 2"));
    }

    @Test
    @DisplayName("54: 보낸 값이 모두 같으면(번호는 하이픈을 넣어도 숫자가 같으면) version·이력 모두 그대로")
    void updateInfoNoChange() {
        Shop shop = shop(3, "새길카센터", "ACTIVE");
        ReflectionTestUtils.setField(shop, "profileVersion", 2);
        when(repository.findForUpdate(3L)).thenReturn(Optional.of(shop));

        ShopInfoResponse response = service.updateInfo(ADMIN, 3,
            new ShopInfoUpdateRequest("새길카센터", "02-000-0000", "123-45-67890", "서울시 새길구 새길로 1", 2));

        assertThat(response.version()).isEqualTo(2);
        verify(logs, never()).save(any());
        verify(repository, never()).existsByBrnAndIdNot(anyString(), any());
    }

    @Test
    @DisplayName("54: version이 다르면 409 CONCURRENT_MODIFICATION — 중복 검사보다 먼저, 아무것도 바꾸지 않음")
    void updateInfoStaleVersion() {
        Shop shop = shop(3, "새길카센터", "ACTIVE");
        ReflectionTestUtils.setField(shop, "profileVersion", 1);
        when(repository.findForUpdate(3L)).thenReturn(Optional.of(shop));
        when(repository.existsByBrnAndIdNot("9876543210", 3L)).thenReturn(true);

        assertThatThrownBy(() -> service.updateInfo(ADMIN, 3,
            new ShopInfoUpdateRequest("새길모터스", "02-000-0000", "9876543210", "주소", 0)))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.CONCURRENT_MODIFICATION));
        assertThat(shop.getName()).isEqualTo("새길카센터");
        assertThat(shop.getProfileVersion()).isEqualTo(1);
        verify(repository, never()).existsByBrnAndIdNot(anyString(), any());
        verify(logs, never()).save(any());
    }

    @Test
    @DisplayName("54: 다른 정비소의 사업자등록번호면 409 CONFLICT + fieldErrors brn, 하이픈·공백을 빼고 비교, 아무것도 바꾸지 않음")
    void updateInfoBrnTaken() {
        Shop shop = shop(3, "새길카센터", "ACTIVE");
        when(repository.findForUpdate(3L)).thenReturn(Optional.of(shop));
        when(repository.existsByBrnAndIdNot("9876543210", 3L)).thenReturn(true);

        assertThatThrownBy(() -> service.updateInfo(ADMIN, 3,
            new ShopInfoUpdateRequest("새길모터스", "02-000-0000", "987-65 43210", "주소", 0)))
            .isInstanceOfSatisfying(BusinessException.class, e -> {
                assertThat(e.code()).isEqualTo(ErrorCode.CONFLICT);
                assertThat(e.fieldErrors()).containsExactly(new FieldErrorDetail("brn", "다른 정비소에 등록된 사업자등록번호입니다."));
            });
        assertThat(shop.getName()).isEqualTo("새길카센터");
        assertThat(shop.getProfileVersion()).isZero();
        verify(logs, never()).save(any());
    }

    @Test
    @DisplayName("54: 자기 정비소의 지금 번호를 그대로 두면 다른 정비소에 같은 번호가 있어도 저장된다(중복을 묻지 않음)")
    void updateInfoKeepsOwnBrn() {
        Shop shop = shop(3, "새길카센터", "ACTIVE");
        when(repository.findForUpdate(3L)).thenReturn(Optional.of(shop));
        when(repository.existsByBrnAndIdNot("1234567890", 3L)).thenReturn(true);

        ShopInfoResponse response = service.updateInfo(ADMIN, 3,
            new ShopInfoUpdateRequest("새길모터스", "02-000-0000", "1234567890", "서울시 새길구 새길로 1", 0));

        assertThat(response.name()).isEqualTo("새길모터스");
        verify(repository, never()).existsByBrnAndIdNot(anyString(), any());
    }

    @Test
    @DisplayName("32: 다른 정비소에 같은 사업자등록번호(숫자로 비교)면 409 CONFLICT + fieldErrors brn, 정비소를 저장하지 않음")
    void registerBrnTaken() {
        when(repository.existsByBrn("1234567890")).thenReturn(true);

        assertThatThrownBy(() -> service.register("새 정비소", "02-0000-0001", "123-45-67890", "주소", ADMIN))
            .isInstanceOfSatisfying(BusinessException.class, e -> {
                assertThat(e.code()).isEqualTo(ErrorCode.CONFLICT);
                assertThat(e.fieldErrors()).extracting(FieldErrorDetail::field).containsExactly("brn");
            });
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("32: 같은 번호가 없으면 저장(숫자만)")
    void registerNewBrn() {
        when(repository.existsByBrn("1234567890")).thenReturn(false);
        when(repository.save(any())).thenAnswer(inv -> {
            Shop saved = inv.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", 9L);
            return saved;
        });

        assertThat(service.register("새 정비소", "02-0000-0001", "123-45-67890", "주소", ADMIN)).isEqualTo(9L);
    }

    @Test
    @DisplayName("53·54: 없는 정비소는 404 NOT_FOUND")
    void infoNotFound() {
        when(repository.findById(999L)).thenReturn(Optional.empty());
        when(repository.findForUpdate(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.findInfo(999))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.NOT_FOUND));
        assertThatThrownBy(() -> service.updateInfo(ADMIN, 999, new ShopInfoUpdateRequest("이름", "02-0000-0033", "1234567890", "주소", 0)))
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
