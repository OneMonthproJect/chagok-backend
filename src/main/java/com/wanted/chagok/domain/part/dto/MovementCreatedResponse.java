package com.wanted.chagok.domain.part.dto;

/** 81 응답: 바뀐 부품과 남긴 이동 한 줄 (chagok-docs#335 계약 2장). */
public record MovementCreatedResponse(PartResponse part, MovementResponse movement) {
}
