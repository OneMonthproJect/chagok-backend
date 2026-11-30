package com.wanted.chagok.screen.target.controller;

import com.wanted.chagok.global.auth.CurrentStaff;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.response.ApiResponse;
import com.wanted.chagok.screen.target.dto.MessageDraftResponse;
import com.wanted.chagok.screen.target.dto.TargetListResponse;
import com.wanted.chagok.screen.target.service.MessageDraftService;
import com.wanted.chagok.screen.target.service.TargetService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * API 14 재점검 대상 목록과 API 28 문자 초안 (08 14·28). 둘 다 읽기만 하는 GET이다. 정비소는 토큰의 {@code shopId}로만 정한다.
 * 연락 결과 기록(API 29)은 {@code domain/contact}가 한다 (chagok-docs#263 결정 (a)).
 */
@RestController
@RequestMapping("/api/targets")
public class TargetController {

    private final TargetService targetService;
    private final MessageDraftService messageDraftService;

    public TargetController(TargetService targetService, MessageDraftService messageDraftService) {
        this.targetService = targetService;
        this.messageDraftService = messageDraftService;
    }

    @GetMapping
    public ApiResponse<TargetListResponse> targets(@CurrentStaff LoginStaff staff) {
        return ApiResponse.ok(targetService.getTargets(staff.shopId()));
    }

    /** API 28 — 고객 한 명의 문자 초안. 동의 고객만, 아니면 404. 사장·정비사 모두 가능(06). */
    @GetMapping("/{customerId}/message-draft")
    public ApiResponse<MessageDraftResponse> messageDraft(@CurrentStaff LoginStaff staff,
                                                          @PathVariable long customerId) {
        return ApiResponse.ok(messageDraftService.draft(staff.shopId(), customerId));
    }
}
