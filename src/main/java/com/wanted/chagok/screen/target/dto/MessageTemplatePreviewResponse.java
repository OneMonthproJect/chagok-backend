package com.wanted.chagok.screen.target.dto;

/** API 65 응답: 정비소명·연락처는 실제 값, 고객·차량은 고정 예시로 채운 문자. 수신거부 줄이 맨 끝에 붙어 있다. */
public record MessageTemplatePreviewResponse(String text) {
}
