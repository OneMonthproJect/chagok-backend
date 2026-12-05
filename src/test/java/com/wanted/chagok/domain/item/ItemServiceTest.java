package com.wanted.chagok.domain.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.wanted.chagok.domain.item.api.ItemRef;
import com.wanted.chagok.domain.item.dto.ItemCreateRequest;
import com.wanted.chagok.domain.item.dto.ItemListResponse;
import com.wanted.chagok.domain.item.dto.ItemUpdateRequest;
import com.wanted.chagok.domain.item.entity.ServiceItem;
import com.wanted.chagok.domain.item.repository.ServiceItemRepository;
import com.wanted.chagok.domain.item.service.ItemService;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * {@code ItemService} 단위 테스트 — Repository는 가짜(DB 없음). shopId 전달, 한 번의 조회, 빈 입력, 오류 모양을 본다.
 * 정렬·Entity 매핑(validate)·정비소 격리 쿼리는 DB가 필요해 {@code ItemServiceDbTest}(dbTest)에서 본다.
 */
@ExtendWith(MockitoExtension.class)
class ItemServiceTest {

    private static final long SHOP = 7L;

    @Mock
    private ServiceItemRepository repository;

    private ItemService service() {
        return new ItemService(repository);
    }

    private static ServiceItem item(long id, boolean active) {
        ServiceItem item = newInstance();
        ReflectionTestUtils.setField(item, "id", id);
        ReflectionTestUtils.setField(item, "shopId", SHOP);
        ReflectionTestUtils.setField(item, "code", "CODE_" + id);
        ReflectionTestUtils.setField(item, "name", "항목" + id);
        ReflectionTestUtils.setField(item, "cycleMonths", (short) 6);
        ReflectionTestUtils.setField(item, "cycleKm", 10_000);
        ReflectionTestUtils.setField(item, "active", active);
        ReflectionTestUtils.setField(item, "sortOrder", (short) id);
        return item;
    }

    private static ServiceItem newInstance() {
        try {
            var ctor = ServiceItem.class.getDeclaredConstructor();
            ctor.setAccessible(true);
            return ctor.newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    @DisplayName("findItems: shopId와 함께 한 번만 조회하고 id→ItemRef로 바꾼다(비활성 포함)")
    void findItems_oneQueryWithShopId() {
        when(repository.findByShopIdAndIdIn(SHOP, Set.of(1L, 2L))).thenReturn(List.of(item(1, true), item(2, false)));

        Map<Long, ItemRef> result = service().findItems(SHOP, List.of(1L, 2L, 1L));

        assertThat(result).containsOnlyKeys(1L, 2L);
        assertThat(result.get(2L).active()).isFalse();
        assertThat(result.get(1L).cycleMonths()).isEqualTo(6);
        assertThat(result.get(1L).cycleKm()).isEqualTo(10_000);
        verify(repository).findByShopIdAndIdIn(SHOP, Set.of(1L, 2L));
    }

    @Test
    @DisplayName("findItems·requireActiveItems: 입력이 비면 조회하지 않고 빈 Map·통과")
    void emptyInput_noQuery() {
        assertThat(service().findItems(SHOP, List.of())).isEmpty();
        service().requireActiveItems(SHOP, List.of(), "purpose.itemIds");

        verifyNoInteractions(repository);
    }

    @Test
    @DisplayName("requireActiveItems: 쓰는 항목 목록에 없는 id(없음·비활성)가 하나라도 있으면 400 INVALID_INPUT, field는 넘겨받은 이름")
    void requireActiveItems_rejectsMissingOrInactive() {
        // 쓰는 항목은 1뿐이다. 3은 없는 항목, 2는 비활성 항목이라 둘 다 이 목록에 없다
        when(repository.findByShopIdAndActiveTrueOrderBySortOrderAscIdAsc(SHOP)).thenReturn(List.of(item(1, true)));

        for (List<Long> ids : List.of(List.of(1L, 3L), List.of(1L, 2L))) {
            assertThatThrownBy(() -> service().requireActiveItems(SHOP, ids, "records[0].itemId"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.code()).isEqualTo(ErrorCode.INVALID_INPUT);
                    assertThat(e.fieldErrors()).extracting("field").containsExactly("records[0].itemId");
                });
        }
    }

    @Test
    @DisplayName("requireActiveItems: 모두 쓰는 항목이면 통과")
    void requireActiveItems_passes() {
        when(repository.findByShopIdAndActiveTrueOrderBySortOrderAscIdAsc(SHOP))
            .thenReturn(List.of(item(1, true), item(2, true)));

        service().requireActiveItems(SHOP, List.of(1L, 2L, 2L), "purpose.itemIds");
    }

    @Test
    @DisplayName("requireActiveItems: 요청 id가 많아도 그 정비소의 쓰는 항목만 한 번 읽고, 받은 id로 IN 조회하지 않는다")
    void requireActiveItems_queryDoesNotGrowWithInput() {
        when(repository.findByShopIdAndActiveTrueOrderBySortOrderAscIdAsc(SHOP)).thenReturn(List.of(item(1, true)));
        List<Long> manyIds = java.util.stream.LongStream.rangeClosed(1, 10_000).boxed().toList();

        assertThatThrownBy(() -> service().requireActiveItems(SHOP, manyIds, "purpose.itemIds"))
            .isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_INPUT));
        verify(repository).findByShopIdAndActiveTrueOrderBySortOrderAscIdAsc(SHOP);
        verify(repository, never()).findByShopIdAndIdIn(anyLong(), any());
    }

    @Test
    @DisplayName("listItems: shopId로 조회한 순서 그대로 08 13 한 줄(ItemListResponse)로 바꾼다")
    void listItems_mapsToResponse() {
        when(repository.findByShopIdOrderBySortOrderAscIdAsc(SHOP)).thenReturn(List.of(item(1, true), item(2, false)));

        List<ItemListResponse> result = service().listItems(SHOP);

        assertThat(result).extracting(ItemListResponse::itemId).containsExactly(1L, 2L);
        assertThat(result.get(0)).isEqualTo(new ItemListResponse(1, "CODE_1", "항목1", 6, 10_000, true, 1));
        assertThat(result.get(1).active()).isFalse();
    }

    @Test
    @DisplayName("findActiveItems: shopId로 조회한 순서 그대로 ItemRef로 바꾼다")
    void findActiveItems_mapsInRepositoryOrder() {
        when(repository.findByShopIdAndActiveTrueOrderBySortOrderAscIdAsc(SHOP)).thenReturn(List.of(item(2, true), item(1, true)));

        assertThat(service().findActiveItems(SHOP)).extracting(ItemRef::itemId).containsExactly(2L, 1L);
    }

    @Test
    @DisplayName("27: 보낸 필드만 바꾸고 나머지는 그대로")
    void updateItem_changesOnlySentFields() {
        ServiceItem target = item(3, true);
        when(repository.findByIdAndShopId(3L, SHOP)).thenReturn(Optional.of(target));
        int km = target.getCycleKm();

        ItemListResponse result = service().updateItem(SHOP, 3L, new ItemUpdateRequest(9, null, null));

        assertThat(result.cycleMonths()).isEqualTo(9);
        assertThat(result.cycleKm()).isEqualTo(km);
        assertThat(result.active()).isTrue();
    }

    @Test
    @DisplayName("27: 켜기·끄기와 세 값을 함께 바꾼다")
    void updateItem_changesAll() {
        ServiceItem target = item(3, true);
        when(repository.findByIdAndShopId(3L, SHOP)).thenReturn(Optional.of(target));

        ItemListResponse result = service().updateItem(SHOP, 3L, new ItemUpdateRequest(12, 20_000, false));

        assertThat(result.cycleMonths()).isEqualTo(12);
        assertThat(result.cycleKm()).isEqualTo(20_000);
        assertThat(result.active()).isFalse();
    }

    @Test
    @DisplayName("27: 없거나 남의 정비소 항목이면 404 NOT_FOUND")
    void updateItem_notFound() {
        when(repository.findByIdAndShopId(99L, SHOP)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().updateItem(SHOP, 99L, new ItemUpdateRequest(null, null, false)))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.NOT_FOUND));
    }

    @Test
    @DisplayName("27: 바꿀 값이 하나도 없으면 400 INVALID_INPUT, 조회도 하지 않는다")
    void updateItem_emptyBody() {
        assertThatThrownBy(() -> service().updateItem(SHOP, 3L, new ItemUpdateRequest(null, null, null)))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_INPUT));

        verifyNoInteractions(repository);
    }

    // ---- API 56 (P1-보완 03-4, chagok-docs#316) ----

    private static ServiceItem item(long id, String code, String name, int sortOrder, boolean active) {
        ServiceItem item = item(id, active);
        ReflectionTestUtils.setField(item, "code", code);
        ReflectionTestUtils.setField(item, "name", name);
        ReflectionTestUtils.setField(item, "sortOrder", (short) sortOrder);
        return item;
    }

    private static List<ServiceItem> defaults() {
        return List.of(item(1, "ENGINE_OIL", "엔진오일", 1, true), item(2, "AIR_CLEANER", "에어클리너", 2, true),
            item(3, "AC_FILTER", "에어컨필터", 3, true), item(4, "BRAKE_PAD", "브레이크패드", 4, true),
            item(5, "TIRE", "타이어 상태 점검", 5, true), item(6, "BATTERY", "배터리", 6, false));
    }

    @Test
    @DisplayName("56: 잠금 조회 한 번 뒤 CUSTOM_1·맨 뒤 순서·쓰는 상태로 저장하고 13의 항목 한 건 모양으로 돌려준다")
    void createItem_firstCustom() {
        when(repository.findByShopIdOrderByIdAsc(SHOP)).thenReturn(defaults());
        when(repository.save(any(ServiceItem.class))).thenAnswer(inv -> {
            ServiceItem saved = inv.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", 7L);
            return saved;
        });

        ItemListResponse created = service().createItem(SHOP, new ItemCreateRequest("  냉각수 ", 24, 40_000));

        assertThat(created).isEqualTo(new ItemListResponse(7, "CUSTOM_1", "냉각수", 24, 40_000, true, 7));
        ArgumentCaptor<ServiceItem> saved = ArgumentCaptor.forClass(ServiceItem.class);
        verify(repository).save(saved.capture());
        assertThat(saved.getValue().getShopId()).isEqualTo(SHOP);
    }

    @Test
    @DisplayName("56: code는 CUSTOM_n 중 가장 큰 n + 1(빈 번호를 다시 쓰지 않음), 순서는 최댓값 + 1")
    void createItem_nextNumberAndOrder() {
        List<ServiceItem> current = new java.util.ArrayList<>(defaults());
        current.add(item(7, "CUSTOM_1", "냉각수", 7, true));
        current.add(item(8, "CUSTOM_3", "와이퍼", 20, false));
        current.add(item(9, "CUSTOM_X", "이상한 코드", 9, true));
        when(repository.findByShopIdOrderByIdAsc(SHOP)).thenReturn(current);
        when(repository.save(any(ServiceItem.class))).thenAnswer(inv -> {
            ServiceItem saved = inv.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", 10L);
            return saved;
        });

        service().createItem(SHOP, new ItemCreateRequest("미션오일", 24, 40_000));

        ArgumentCaptor<ServiceItem> saved = ArgumentCaptor.forClass(ServiceItem.class);
        verify(repository).save(saved.capture());
        assertThat(saved.getValue().getCode()).isEqualTo("CUSTOM_4");
        assertThat(saved.getValue().getSortOrder()).isEqualTo((short) 21);
        assertThat(saved.getValue().isActive()).isTrue();
    }

    @Test
    @DisplayName("56: 같은 이름(앞뒤 공백 무시, 꺼진 항목 포함)이면 409 CONFLICT이고 저장하지 않는다 — 문구에 이름을 넣지 않는다")
    void createItem_duplicateName() {
        when(repository.findByShopIdOrderByIdAsc(SHOP)).thenReturn(defaults());

        for (String name : new String[] {"엔진오일", "배터리"}) { // 배터리는 꺼진 항목
            assertThatThrownBy(() -> service().createItem(SHOP, new ItemCreateRequest(name, 6, 10_000)))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.code()).isEqualTo(ErrorCode.CONFLICT);
                    assertThat(e.getMessage()).doesNotContain(name);
                });
        }
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("56: 이미 12개(꺼진 항목 포함)면 400 INVALID_INPUT, field name — 중복보다 먼저")
    void createItem_limit() {
        List<ServiceItem> twelve = new java.util.ArrayList<>(defaults());
        for (int i = 1; i <= 6; i++) {
            twelve.add(item(6 + i, "CUSTOM_" + i, "추가" + i, 6 + i, i % 2 == 0));
        }
        when(repository.findByShopIdOrderByIdAsc(SHOP)).thenReturn(twelve);

        assertThatThrownBy(() -> service().createItem(SHOP, new ItemCreateRequest("엔진오일", 6, 10_000)))
            .isInstanceOfSatisfying(BusinessException.class, e -> {
                assertThat(e.code()).isEqualTo(ErrorCode.INVALID_INPUT);
                assertThat(e.fieldErrors()).extracting(f -> f.field() + ":" + f.reason())
                    .containsExactly("name:항목은 12개까지 만들 수 있습니다.");
            });
        verify(repository, never()).save(any());
    }
}
