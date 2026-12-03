package com.wanted.chagok.domain.item.controller;

import com.wanted.chagok.domain.item.dto.ItemCreateRequest;
import com.wanted.chagok.domain.item.dto.ItemListResponse;
import com.wanted.chagok.domain.item.dto.ItemUpdateRequest;
import com.wanted.chagok.domain.item.service.ItemService;
import com.wanted.chagok.global.auth.CurrentStaff;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.response.ApiResponse;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** API 13 정비 항목·주기 (08 5장 앞), API 27 기준표 수정(사장). 정비소는 토큰의 {@code shopId}로만 정한다(I-3, X7). */
@RestController
@RequestMapping("/api/items")
public class ItemController {

    private final ItemService itemService;

    public ItemController(ItemService itemService) {
        this.itemService = itemService;
    }

    @GetMapping
    public ApiResponse<List<ItemListResponse>> list(@CurrentStaff LoginStaff staff) {
        return ApiResponse.ok(itemService.listItems(staff.shopId()));
    }

    /** API 56 새 항목 추가 (P1-보완 03-4, chagok-docs#316). 사장만 — SecurityConfig. 응답은 13의 항목 한 건 */
    @PostMapping
    public ApiResponse<ItemListResponse> create(@CurrentStaff LoginStaff staff, @Valid @RequestBody ItemCreateRequest request) {
        return ApiResponse.ok(itemService.createItem(staff.shopId(), request));
    }

    @PatchMapping("/{itemId}")
    public ApiResponse<ItemListResponse> update(@CurrentStaff LoginStaff staff, @PathVariable long itemId,
                                                @Valid @RequestBody ItemUpdateRequest request) {
        return ApiResponse.ok(itemService.updateItem(staff.shopId(), itemId, request));
    }
}
