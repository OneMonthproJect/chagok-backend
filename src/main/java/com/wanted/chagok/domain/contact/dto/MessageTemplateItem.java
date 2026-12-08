package com.wanted.chagok.domain.contact.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.LocalDateTime;

/**
 * API 62·63·64의 템플릿 한 줄. 행이 없으면 기본 본문, {@code isDefault = true}, {@code version = 0}, {@code updatedAt = null}이다.
 */
public record MessageTemplateItem(
        String type,
        String body,
        @JsonProperty("isDefault") boolean isDefault,
        int version,
        LocalDateTime updatedAt) {
}
