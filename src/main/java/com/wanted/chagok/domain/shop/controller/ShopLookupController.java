package com.wanted.chagok.domain.shop.controller;

import com.wanted.chagok.domain.shop.dto.AddressSearchResponse;
import com.wanted.chagok.domain.shop.dto.BusinessStatusRequest;
import com.wanted.chagok.domain.shop.dto.BusinessStatusResponse;
import com.wanted.chagok.domain.shop.service.ShopLookupService;
import com.wanted.chagok.global.response.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 서비스 관리자가 정비소 개설·정보 수정(S-10) 때 쓰는 외부 공공데이터 조회: API 59 주소 검색, 60 사업자 상태조회 (chagok-docs#317 02-2,
 * #315 ② 승인). 권한은 {@code SecurityConfig}의 {@code /api/admin/**} 규칙 한 곳(사장·정비사 403, X18). 외부 호출·키·결과 해석은
 * Service와 같은 패키지의 클라이언트({@code AddressSearchClient}·{@code BusinessStatusClient})가 한다.
 */
@RestController
@RequestMapping("/api/admin")
public class ShopLookupController {

    private final ShopLookupService shopLookupService;

    public ShopLookupController(ShopLookupService shopLookupService) {
        this.shopLookupService = shopLookupService;
    }

    @GetMapping("/address-search")
    public ApiResponse<AddressSearchResponse> searchAddress(@RequestParam(required = false) String keyword,
        @RequestParam(required = false) Integer page) {
        return ApiResponse.ok(shopLookupService.searchAddress(keyword, page));
    }

    @PostMapping("/business-status")
    public ApiResponse<BusinessStatusResponse> businessStatus(@Valid @RequestBody BusinessStatusRequest request) {
        return ApiResponse.ok(shopLookupService.checkBusinessStatus(request.digits()));
    }
}
