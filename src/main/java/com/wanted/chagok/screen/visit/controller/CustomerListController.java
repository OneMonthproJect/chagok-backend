package com.wanted.chagok.screen.visit.controller;

import com.wanted.chagok.global.auth.CurrentStaff;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.response.ApiResponse;
import com.wanted.chagok.global.web.PageLimit;
import com.wanted.chagok.global.web.SortSpec;
import com.wanted.chagok.screen.visit.dto.CustomerListResponse;
import com.wanted.chagok.screen.visit.service.CustomerListService;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * API 05 고객 검색·목록 (08 05). P1부터 고객 지표 때문에 {@code screen/visit}이 받는다(D-80, 경로·기존 필드 그대로). 정비소는 토큰의
 * {@code shopId}로만 정한다(X8: 요청의 shopId는 읽지 않는다). {@code sort}는 P2-E5 공통 목록 규약({@link CustomerListService#SORTS}). 등록(06)·수정(22)은 {@code domain/customer}의 컨트롤러다.
 */
@RestController
@RequestMapping("/api/customers")
public class CustomerListController {

    private final CustomerListService customerListService;

    public CustomerListController(CustomerListService customerListService) {
        this.customerListService = customerListService;
    }

    @GetMapping
    public ApiResponse<CustomerListResponse> search(@CurrentStaff LoginStaff staff,
        @RequestParam(required = false) @Size(max = 50, message = "50자 이하로 입력해 주세요.") String q,
        @RequestParam(required = false) Integer page,
        @RequestParam(required = false) Integer size,
        @RequestParam(defaultValue = "false") boolean includeInactive,
        @RequestParam(required = false) String sort) {
        return ApiResponse.ok(customerListService.search(staff.shopId(), q, PageLimit.of(page, size), includeInactive,
            SortSpec.parse(sort, CustomerListService.SORTS, CustomerListService.DEFAULT_SORT)));
    }
}
