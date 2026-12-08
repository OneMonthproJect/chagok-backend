package com.wanted.chagok.domain.contact.dto;

import com.wanted.chagok.domain.contact.entity.ContactResult;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * API 29 연락 결과 기록 요청 (08 29번, 04 F-CON-02). 요청에 {@code shopId}·기록한 계정이 없다 — 정비소와 계정은 토큰에서만 온다
 * (08 0.1). 본문에 {@code shopId}가 와도 읽지 않는다 (X8).
 *
 * @param customerId 그 정비소 고객. 다른 정비소·없는 번호는 404 (service)
 * @param result     결과 6개 값. 그 밖의 값은 JSON 읽기 단계에서 400
 * @param memo       메모, ~200자. 없거나 공백뿐이면 저장하지 않는다
 */
public record ContactCreateRequest(
        @NotNull(message = "필수 입력입니다.")
        Long customerId,
        @NotNull(message = "필수 입력입니다.")
        ContactResult result,
        @Size(max = 200, message = "200자 이하로 입력해 주세요.")
        String memo) {
}
