package com.wanted.chagok.domain.contact.controller;

import com.wanted.chagok.domain.contact.dto.MessageTemplateItem;
import com.wanted.chagok.domain.contact.dto.MessageTemplateListResponse;
import com.wanted.chagok.domain.contact.dto.MessageTemplateUpdateRequest;
import com.wanted.chagok.domain.contact.service.MessageTemplateService;
import com.wanted.chagok.global.auth.CurrentStaff;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.response.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * API 62~64 문자 템플릿 (P2-A2, F-CON-01 정비소별 문구 수정). 요청 받기·응답 변환만 하고 규칙은 service가 한다 (CONVENTIONS 5장).
 * 사장 전용이며 권한은 {@code SecurityConfig}가 본다(정비사 403). 정비소·계정은 토큰에서만 온다 — 경로에는 {@code type}뿐이다.
 */
@RestController
@RequestMapping("/api/message-templates")
public class MessageTemplateController {

    private final MessageTemplateService service;

    public MessageTemplateController(MessageTemplateService service) {
        this.service = service;
    }

    @GetMapping
    public ApiResponse<MessageTemplateListResponse> list(@CurrentStaff LoginStaff staff) {
        return ApiResponse.ok(service.list(staff.shopId()));
    }

    @PutMapping("/{type}")
    public ApiResponse<MessageTemplateItem> save(@CurrentStaff LoginStaff staff, @PathVariable String type,
                                                 @Valid @RequestBody MessageTemplateUpdateRequest request) {
        return ApiResponse.ok(service.save(staff.shopId(), staff.staffId(), type, request.body(), request.version()));
    }

    @DeleteMapping("/{type}")
    public ApiResponse<MessageTemplateItem> reset(@CurrentStaff LoginStaff staff, @PathVariable String type) {
        return ApiResponse.ok(service.reset(staff.shopId(), type));
    }
}
