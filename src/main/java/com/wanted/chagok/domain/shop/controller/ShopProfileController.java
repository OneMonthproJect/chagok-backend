package com.wanted.chagok.domain.shop.controller;

import com.wanted.chagok.domain.shop.api.BusinessHoursView;
import com.wanted.chagok.domain.shop.dto.AddressSearchResponse;
import com.wanted.chagok.domain.shop.dto.ClosureDeleteResponse;
import com.wanted.chagok.domain.shop.dto.ShopProfileRequest;
import com.wanted.chagok.domain.shop.dto.ShopProfileResponse;
import com.wanted.chagok.domain.shop.dto.ShopProfileSaveResponse;
import com.wanted.chagok.domain.shop.service.ShopHoursService;
import com.wanted.chagok.domain.shop.service.ShopLookupService;
import com.wanted.chagok.domain.shop.service.ShopProfileService;
import com.wanted.chagok.global.auth.CurrentStaff;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.response.ApiResponse;
import jakarta.validation.Valid;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 사장이 채우는 사업장정보 (P2-E1, 계약 chagok-docs#335 issuecomment-7382745373): 67 조회·68 저장, 69 운영시간 조회, 72 임시 휴무 삭제,
 * 73 주소 검색(59와 같은 서비스, 사장 경로). 70·71은 걸리는 예약을 함께 돌려주므로 {@code screen/businesshours}가 맡는다.
 * 정비소는 토큰의 {@code shopId}만 쓴다(X8). 권한은 {@code SecurityConfig}: 68·72·73은 사장만, 67·69는 사장·정비사.
 */
@RestController
@RequestMapping("/api/shop")
public class ShopProfileController {

    private final ShopProfileService profileService;
    private final ShopHoursService hoursService;
    private final ShopLookupService lookupService;

    public ShopProfileController(ShopProfileService profileService, ShopHoursService hoursService, ShopLookupService lookupService) {
        this.profileService = profileService;
        this.hoursService = hoursService;
        this.lookupService = lookupService;
    }

    @GetMapping("/profile")
    public ApiResponse<ShopProfileResponse> profile(@CurrentStaff LoginStaff staff) {
        return ApiResponse.ok(profileService.get(staff));
    }

    @PutMapping("/profile")
    public ApiResponse<ShopProfileSaveResponse> saveProfile(@CurrentStaff LoginStaff staff,
                                                            @Valid @RequestBody ShopProfileRequest request) {
        return ApiResponse.ok(profileService.update(staff, request));
    }

    @GetMapping("/business-hours")
    public ApiResponse<BusinessHoursView> businessHours(@CurrentStaff LoginStaff staff) {
        return ApiResponse.ok(hoursService.view(staff.shopId()));
    }

    @DeleteMapping("/closures/{date}")
    public ApiResponse<ClosureDeleteResponse> deleteClosure(@CurrentStaff LoginStaff staff,
                                                            @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return ApiResponse.ok(new ClosureDeleteResponse(hoursService.deleteClosure(staff.shopId(), staff.staffId(), date)));
    }

    @GetMapping("/address-search")
    public ApiResponse<AddressSearchResponse> searchAddress(@RequestParam(required = false) String keyword,
                                                            @RequestParam(required = false) Integer page) {
        return ApiResponse.ok(lookupService.searchAddress(keyword, page));
    }
}
