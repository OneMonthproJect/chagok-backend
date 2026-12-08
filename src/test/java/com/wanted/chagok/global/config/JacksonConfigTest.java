package com.wanted.chagok.global.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@link JacksonConfig}의 요청 본문 타입 규칙 (08 0.2·0.3 「타입 불일치 → 400」, chagok-backend#312 API-1). DB·Spring 없이
 * 설정 두 개를 그대로 얹은 {@link JsonMapper}로 읽어 본다. Jackson 기본값이 바뀌어 다시 바꿔 받기 시작하면 여기서 실패한다.
 * HTTP 응답 모양(400 {@code INVALID_INPUT}, fieldErrors 빈 배열)은 {@link StrictJsonTypeHttpTest}.
 */
class JacksonConfigTest {

    enum Kind { CONTACTED, ABSENT }

    record Sample(Integer i, Long l, BigDecimal d, Boolean b, String s, Kind e, LocalDate date, LocalDateTime dateTime) {
    }

    private static final JsonMapper MAPPER = mapper();

    private static JsonMapper mapper() {
        JacksonConfig config = new JacksonConfig();
        JsonMapper.Builder builder = JsonMapper.builder();
        config.localDateTimeFormat().customize(builder);
        config.strictScalarTypes().customize(builder);
        return builder.build();
    }

    private static Sample read(String json) {
        return MAPPER.readValue(json, Sample.class);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
        "{\"i\":\"1\"}", "{\"i\":\" 999 \"}", "{\"l\":\"999999\"}", "{\"d\":\"1.5\"}",   // 숫자 문자열 → 숫자
        "{\"i\":\"\"}", "{\"l\":\"\"}", "{\"d\":\"\"}",                                // 빈 문자열 → 숫자(null로 받던 것)
        "{\"b\":\"true\"}", "{\"b\":\"TRUE\"}", "{\"b\":\"false\"}", "{\"b\":1}", "{\"b\":0}", "{\"b\":\"\"}", // → 불리언
        "{\"s\":12345}", "{\"s\":1.5}", "{\"s\":true}",                               // 숫자·불리언 → 문자열
        "{\"e\":1}", "{\"e\":0}",                                                     // 숫자 → 열거형 순번
        "{\"date\":20000}",                                                           // 정수(epoch day) → 날짜
        "{\"i\":1.5}"                                                                 // 소수 → 정수 (기존 규칙 유지)
    })
    @DisplayName("타입이 다른 값은 바꿔 받지 않고 읽기 실패 (→ 400 INVALID_INPUT)")
    void mismatchedTypesFail(String json) {
        assertThatThrownBy(() -> read(json)).isInstanceOf(JacksonException.class);
    }

    @Test
    @DisplayName("요청 표의 타입대로 보낸 값은 그대로 받는다: 정수·소수 → BigDecimal, 정수 → Long, 날짜·일시 문자열, null·누락")
    void matchingTypesPass() {
        Sample sample = read("""
            {"i":7,"l":9999999999,"d":3,"b":true,"s":"김민수","e":"ABSENT",
             "date":"2026-12-01","dateTime":"2026-12-01T10:00:00"}""");

        assertThat(sample.i()).isEqualTo(7);
        assertThat(sample.l()).isEqualTo(9_999_999_999L);
        assertThat(sample.d()).isEqualByComparingTo("3");
        assertThat(sample.b()).isTrue();
        assertThat(sample.s()).isEqualTo("김민수");
        assertThat(sample.e()).isEqualTo(Kind.ABSENT);
        assertThat(sample.date()).isEqualTo(LocalDate.of(2026, 12, 1));
        assertThat(sample.dateTime()).isEqualTo(LocalDateTime.of(2026, 12, 1, 10, 0));

        assertThat(read("{\"d\":1.5}").d()).isEqualByComparingTo("1.5");
        assertThat(read("{\"date\":\"\",\"dateTime\":\"\"}").date()).isNull(); // 날짜·일시 빈 문자열 → null(필수면 @NotNull 칸 오류, API-1 전과 같음)
        assertThat(read("{\"dateTime\":\"\"}").dateTime()).isNull();
        assertThat(read("{\"s\":\"\"}").s()).isEmpty();   // 문자열 칸의 빈 문자열(20 cancelReason·메모 등)은 문자열 그대로
        Sample empty = read("{\"i\":null,\"b\":null,\"s\":null,\"e\":null}");
        assertThat(empty).isEqualTo(new Sample(null, null, null, null, null, null, null, null));
        assertThat(read("{}")).isEqualTo(empty);
    }

    @Test
    @DisplayName("일시 응답은 기존 형식 그대로 \"2026-11-24T10:00:00\" (시간대·소수 초 없음, 08 0.1)")
    void localDateTimeFormatUnchanged() {
        String json = MAPPER.writeValueAsString(new Sample(null, null, null, null, null, null,
            LocalDate.of(2026, 11, 24), LocalDateTime.of(2026, 11, 24, 10, 0, 0, 123_000_000)));

        assertThat(json).contains("\"date\":\"2026-11-24\"").contains("\"dateTime\":\"2026-11-24T10:00:00\"");
    }
}
