package com.wanted.chagok.screen.target.controller;

import com.wanted.chagok.global.auth.CurrentStaff;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.response.ApiResponse;
import com.wanted.chagok.screen.target.dto.MessageTemplatePreviewRequest;
import com.wanted.chagok.screen.target.dto.MessageTemplatePreviewResponse;
import com.wanted.chagok.screen.target.service.MessageTemplatePreviewService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * API 65 문자 템플릿 미리보기 (P2-A2). 사장 전용이며 권한은 {@code SecurityConfig}의 {@code /api/message-templates/**} 규칙이 본다.
 * 경로가 62~64와 같은 묶음이라 이 컨트롤러도 {@code /api/message-templates} 아래에 둔다.
 */
@RestController
@RequestMapping("/api/message-templates")
public class MessageTemplatePreviewController {

    private final MessageTemplatePreviewService service;

    public MessageTemplatePreviewController(MessageTemplatePreviewService service) {
        this.service = service;
    }

    @PostMapping("/preview")
    public ApiResponse<MessageTemplatePreviewResponse> preview(@CurrentStaff LoginStaff staff,
                                                               @Valid @RequestBody MessageTemplatePreviewRequest request) {
        return ApiResponse.ok(service.preview(staff.shopId(), request.type(), request.body()));
    }
}
