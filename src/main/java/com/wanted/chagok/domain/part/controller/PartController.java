package com.wanted.chagok.domain.part.controller;

import com.wanted.chagok.domain.part.dto.MovementCreateRequest;
import com.wanted.chagok.domain.part.dto.MovementCreatedResponse;
import com.wanted.chagok.domain.part.dto.MovementResponse;
import com.wanted.chagok.domain.part.dto.PartCreateRequest;
import com.wanted.chagok.domain.part.dto.PartPageResponse;
import com.wanted.chagok.domain.part.dto.PartResponse;
import com.wanted.chagok.domain.part.dto.PartUpdateRequest;
import com.wanted.chagok.domain.part.dto.PartVersionRequest;
import com.wanted.chagok.domain.part.service.PartService;
import com.wanted.chagok.global.auth.CurrentStaff;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.response.ApiResponse;
import jakarta.validation.Valid;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * API 75~82 정비 부품 재고 1단계 (chagok-docs#335 계약 issuecomment-7396500191). 요청 받기·검증·응답 변환만 하고 업무 판단은 service가 한다
 * (CONVENTIONS 5장). 정비소와 기록한 계정은 요청 값이 아니라 로그인 정보에서만 온다(08 0.1, X8).
 * 권한: 75·76·82는 사장·정비사, 77~81은 사장만 — {@code SecurityConfig} 한 곳에서 막는다(정비사 403, 서비스 관리자 403 X18).
 */
@RestController
@RequestMapping("/api/parts")
public class PartController {

    private final PartService partService;

    public PartController(PartService partService) {
        this.partService = partService;
    }

    /** 75 */
    @GetMapping
    public ApiResponse<PartPageResponse<PartResponse>> list(@CurrentStaff LoginStaff staff,
                                                            @RequestParam(required = false) String q,
                                                            @RequestParam(required = false) String category,
                                                            @RequestParam(required = false) String stock,
                                                            @RequestParam(required = false) Boolean active,
                                                            @RequestParam(required = false) Integer page,
                                                            @RequestParam(required = false) Integer size) {
        return ApiResponse.ok(partService.list(staff.shopId(), q, category, stock, active, page, size));
    }

    /** 76 */
    @GetMapping("/{partId}")
    public ApiResponse<PartResponse> get(@CurrentStaff LoginStaff staff, @PathVariable long partId) {
        return ApiResponse.ok(partService.get(staff.shopId(), partId));
    }

    /** 77 */
    @PostMapping
    public ApiResponse<PartResponse> create(@CurrentStaff LoginStaff staff, @RequestBody PartCreateRequest request) {
        return ApiResponse.ok(partService.create(staff.shopId(), staff.staffId(), request));
    }

    /** 78 */
    @PatchMapping("/{partId}")
    public ApiResponse<PartResponse> update(@CurrentStaff LoginStaff staff, @PathVariable long partId,
                                            @Valid @RequestBody PartUpdateRequest request) {
        return ApiResponse.ok(partService.update(staff.shopId(), partId, request));
    }

    /** 79 */
    @PostMapping("/{partId}/deactivate")
    public ApiResponse<PartResponse> deactivate(@CurrentStaff LoginStaff staff, @PathVariable long partId,
                                                @Valid @RequestBody PartVersionRequest request) {
        return ApiResponse.ok(partService.changeActive(staff.shopId(), partId, false, request.version()));
    }

    /** 80 */
    @PostMapping("/{partId}/activate")
    public ApiResponse<PartResponse> activate(@CurrentStaff LoginStaff staff, @PathVariable long partId,
                                              @Valid @RequestBody PartVersionRequest request) {
        return ApiResponse.ok(partService.changeActive(staff.shopId(), partId, true, request.version()));
    }

    /** 81 */
    @PostMapping("/{partId}/movements")
    public ApiResponse<MovementCreatedResponse> move(@CurrentStaff LoginStaff staff, @PathVariable long partId,
                                                     @Valid @RequestBody MovementCreateRequest request) {
        return ApiResponse.ok(partService.move(staff.shopId(), staff.staffId(), partId, request));
    }

    /** 82 */
    @GetMapping("/{partId}/movements")
    public ApiResponse<PartPageResponse<MovementResponse>> history(
        @CurrentStaff LoginStaff staff, @PathVariable long partId,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
        @RequestParam(required = false) Integer page,
        @RequestParam(required = false) Integer size) {
        return ApiResponse.ok(partService.history(staff.shopId(), partId, from, to, page, size));
    }
}
