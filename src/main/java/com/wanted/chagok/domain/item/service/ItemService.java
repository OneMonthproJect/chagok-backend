package com.wanted.chagok.domain.item.service;

import com.wanted.chagok.domain.item.api.ItemInitializer;
import com.wanted.chagok.domain.item.api.ItemReader;
import com.wanted.chagok.domain.item.api.ItemRef;
import com.wanted.chagok.domain.item.dto.ItemCreateRequest;
import com.wanted.chagok.domain.item.dto.ItemListResponse;
import com.wanted.chagok.domain.item.dto.ItemUpdateRequest;
import com.wanted.chagok.domain.item.entity.ServiceItem;
import com.wanted.chagok.domain.item.repository.ServiceItemRepository;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@link ItemReader} 구현 (F-MNT-01 항목). 다른 도메인은 이 클래스가 아니라 {@code item.api}만 본다.
 * 모든 조회는 {@code shopId}와 함께 한다(I-3). API 13(항목 목록)도 이 클래스가 만든다.
 */
@Service
@Transactional(readOnly = true)
public class ItemService implements ItemReader, ItemInitializer {

    private static final String NOT_USABLE = "사용할 수 없는 항목입니다.";
    /** API 56 항목 수 상한(꺼진 항목 포함, chagok-docs#316 ④ 사용자 결정 2026-12-02) */
    static final int MAX_ITEMS = 12;
    /** API 56 정비소가 추가한 항목의 code 앞부분(08 0.4 확장, 기본 6개 code와 겹치지 않음) */
    static final String CUSTOM_PREFIX = "CUSTOM_";

    private final ServiceItemRepository items;

    public ItemService(ServiceItemRepository items) {
        this.items = items;
    }

    /**
     * API 13. 그 정비소의 항목 전부를 {@code sortOrder} 순으로. 응답에 {@code active}가 있으므로 비활성도 싣는다
     * (P0는 6개 모두 active, 08 13 · D-63 B01). 쓰는 항목만 필요한 호출자는 {@link #findActiveItems}.
     */
    public List<ItemListResponse> listItems(long shopId) {
        return items.findByShopIdOrderBySortOrderAscIdAsc(shopId).stream()
            .map(ItemListResponse::from)
            .toList();
    }

    /**
     * API 27 항목 기준표 수정 (08 8장 27, F-ITEM-01). 그 정비소의 항목만(없거나 남의 정비소는 404, X8), 보낸 필드만 바꾼다.
     * 보낼 값이 하나도 없으면 400. 상태는 저장하지 않으므로 바꾼 값은 다음 계산부터 바로 쓰인다.
     */
    @Transactional
    public ItemListResponse updateItem(long shopId, long itemId, ItemUpdateRequest request) {
        if (request.isEmpty()) {
            throw BusinessException.invalidField("body", "바꿀 값을 하나 이상 보내야 합니다.");
        }
        ServiceItem item = items.findByIdAndShopId(itemId, shopId)
            .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        item.update(request.cycleMonths(), request.cycleKm(), request.active());
        return ItemListResponse.from(item);
    }

    /**
     * API 56 새 항목 추가 (P1-보완 03-4, chagok-docs#316, 계약 #317 issuecomment-7343768480). 사장만(SecurityConfig).
     * 확인 순서: 형식·범위(DTO 400) → 그 정비소 항목 잠금 → 상한 {@value #MAX_ITEMS}개(꺼진 항목 포함, 400 {@code name}) →
     * 같은 이름(꺼진 항목 포함, 409 {@code CONFLICT}) → 저장. {@code code}는 {@code CUSTOM_n}(가장 큰 n + 1), 순서는 맨 뒤.
     * 항목 이름은 정비소 자유 입력이라 예외 문구·로그에 넣지 않는다(#316 ⑩).
     */
    @Transactional
    public ItemListResponse createItem(long shopId, ItemCreateRequest request) {
        List<ServiceItem> current = items.findByShopIdOrderByIdAsc(shopId);
        if (current.size() >= MAX_ITEMS) {
            throw BusinessException.invalidField("name", "항목은 " + MAX_ITEMS + "개까지 만들 수 있습니다.");
        }
        if (current.stream().anyMatch(item -> item.getName().strip().equals(request.name()))) {
            throw new BusinessException(ErrorCode.CONFLICT);
        }
        int nextNumber = current.stream()
            .map(ServiceItem::getCode)
            .filter(code -> code.startsWith(CUSTOM_PREFIX))
            .map(code -> code.substring(CUSTOM_PREFIX.length()))
            .filter(n -> n.matches("\\d{1,9}"))
            .mapToInt(Integer::parseInt)
            .max().orElse(0) + 1;
        int nextOrder = current.stream().mapToInt(item -> item.getSortOrder()).max().orElse(0) + 1;
        ServiceItem created = items.save(ServiceItem.custom(shopId, CUSTOM_PREFIX + nextNumber, request.name(),
            request.cycleMonths(), request.cycleKm(), nextOrder));
        return ItemListResponse.from(created);
    }

    /** API 32 정비소 개설: 기본 기준표 6행(07 3.6 D-01)을 만든다. {@code UNIQUE(shop_id, code)}라 같은 정비소에 두 번 만들 수 없다. */
    @Override
    @Transactional
    public void createDefaultItems(long shopId) {
        items.saveAll(ServiceItem.defaultSet(shopId));
    }

    @Override
    public List<ItemRef> findActiveItems(long shopId) {
        return items.findByShopIdAndActiveTrueOrderBySortOrderAscIdAsc(shopId).stream()
            .map(ItemService::toRef)
            .toList();
    }

    @Override
    public Map<Long, ItemRef> findItems(long shopId, Collection<Long> itemIds) {
        Set<Long> ids = distinctIds(itemIds);
        if (ids.isEmpty()) {
            return Map.of();
        }
        return items.findByShopIdAndIdIn(shopId, ids).stream()
            .collect(Collectors.toMap(ServiceItem::getId, ItemService::toRef, (a, b) -> a));
    }

    /**
     * 받은 id로 조회하지 않고 그 정비소의 쓰는 항목을 읽어 메모리에서 비교한다. 그래서 요청 배열({@code records[]}·
     * {@code purpose.itemIds})이 길어도 DB 조회는 한 번이고 그 크기가 입력과 무관하다. 판정은 id로 조회할 때와 같다 —
     * 없음·남의 정비소·쓰지 않는 항목은 모두 쓰는 항목 목록에 없으므로 같은 400이다(X11).
     */
    // LIMIT: 정비소의 항목은 최대 12개다(기본 6 + API 56 추가, chagok-docs#316). 상한을 크게 올려
    // 정비소당 항목이 수백 개를 넘으면 이 전체 읽기를 다시 본다.
    @Override
    public void requireActiveItems(long shopId, Collection<Long> itemIds, String field) {
        Set<Long> ids = distinctIds(itemIds);
        if (ids.isEmpty()) {
            return;
        }
        Set<Long> usable = items.findByShopIdAndActiveTrueOrderBySortOrderAscIdAsc(shopId).stream()
            .map(ServiceItem::getId)
            .collect(Collectors.toSet());
        if (!usable.containsAll(ids)) {
            throw BusinessException.invalidField(field, NOT_USABLE);
        }
    }

    private static Set<Long> distinctIds(Collection<Long> itemIds) {
        if (itemIds == null) {
            return Set.of();
        }
        return itemIds.stream().filter(Objects::nonNull).collect(Collectors.toCollection(HashSet::new));
    }

    private static ItemRef toRef(ServiceItem item) {
        return new ItemRef(item.getId(), item.getCode(), item.getName(), item.getCycleMonths().intValue(),
            item.getCycleKm(), item.isActive(), item.getSortOrder().intValue());
    }
}
