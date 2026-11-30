package com.wanted.chagok.domain.contact.controller;

import com.wanted.chagok.domain.contact.dto.ContactCreateRequest;
import com.wanted.chagok.domain.contact.dto.ContactCreateResponse;
import com.wanted.chagok.domain.contact.service.ContactService;
import com.wanted.chagok.global.auth.CurrentStaff;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.response.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * API 29 연락 결과 기록 (08 29번, 04 F-CON-02). 요청 받기·검증·응답 변환만 하고 업무 판단은 service가 한다 (CONVENTIONS 5장).
 * 정비소와 기록한 계정은 요청 값이 아니라 로그인 정보에서만 온다. 사장·정비사 모두 가능하다(D-57) — 권한은 {@code SecurityConfig}의
 * {@code /api/**} 규칙이 한 곳에서 본다. 문자 초안(API 28)은 {@code screen/target}이 조립한다 (chagok-docs#263 (a)).
 */
@RestController
@RequestMapping("/api/contacts")
public class ContactController {

    private final ContactService contactService;

    public ContactController(ContactService contactService) {
        this.contactService = contactService;
    }

    @PostMapping
    public ApiResponse<ContactCreateResponse> record(@CurrentStaff LoginStaff staff,
                                                     @Valid @RequestBody ContactCreateRequest request) {
        return ApiResponse.ok(contactService.record(staff.shopId(), staff.staffId(), request));
    }
}
