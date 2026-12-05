package com.wanted.chagok.screen.target.dto;

/**
 * API 28 문자 초안 응답 (08 28번, 04 F-CON-01). 값만 담는다. 차곡은 문자를 발송하지 않고 사람이 이 {@code text}를 복사하거나
 * 문자 앱으로 열어 보낸다(PC는 복사, 폰·태블릿은 문자 앱 열기).
 *
 * @param customerId 요청 경로의 고객 번호
 * @param phone      고객 연락처 — 발송용이라 마스킹하지 않은 전체 번호 (04 F-CON-01)
 * @param text       고정 템플릿 1종으로 만든 문자. 끝에 수신거부 안내 한 줄이 고정으로 붙는다 (D-81, 05 POL-115)
 */
public record MessageDraftResponse(long customerId, String phone, String text) {
}
