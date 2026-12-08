package com.wanted.chagok.global.config;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.cfg.EnumFeature;
import tools.jackson.databind.type.LogicalType;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.ext.javatime.ser.LocalDateTimeSerializer;
import tools.jackson.databind.module.SimpleModule;

/**
 * 일시는 {@code "2026-11-24T10:00:00"} — Asia/Seoul, 시간대 표기·소수 초 없음 (08 0.1, M1 확정 15번). {@code Z}·오프셋을 붙이지 않는다.
 * 날짜({@code LocalDate})는 Jackson 기본 {@code "2026-11-24"} 그대로.
 *
 * <p>요청 본문의 값 타입이 요청 표와 다르면 바꿔 받지 않고 400 {@code INVALID_INPUT}(fieldErrors 빈 배열)으로 막는다
 * (08 0.2 「값의 타입이 맞지 않음」·0.3 「타입 불일치」, chagok-backend#312 API-1). {@link #strictScalarTypes()} 참고.
 */
@Configuration
public class JacksonConfig {

    public static final DateTimeFormatter LOCAL_DATE_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss");

    @Bean
    public JsonMapperBuilderCustomizer localDateTimeFormat() {
        return builder -> builder
            .addModule(new SimpleModule("chagok-date-time")
                .addSerializer(LocalDateTime.class, new LocalDateTimeSerializer(LOCAL_DATE_TIME)))
            // 정수 자리에 소수(1.5)가 오면 잘라서 받지 않고 400으로 막는다 (08 0.1: 정수가 아닌 값은 400 INVALID_INPUT)
            .withCoercionConfig(LogicalType.Integer,
                cfg -> cfg.setCoercion(CoercionInputShape.Float, CoercionAction.Fail));
    }

    /**
     * 타입이 다른 값을 바꿔 받지 않는다 (08 0.2·0.3, chagok-backend#312 API-1). Jackson 기본값은 아래를 모두 받아 주었다.
     * <ul>
     *   <li>문자열 → 숫자·불리언 ({@code "version":"0"}, {@code "consent":"true"}), 빈 문자열 → null, 숫자 1·0 → 불리언:
     *       {@code ALLOW_COERCION_OF_SCALARS}를 끈다</li>
     *   <li>숫자·불리언 → 문자열 ({@code "password":1234}, {@code "name":true}): 문자열 칸의 Integer·Float·Boolean 입력을 막는다</li>
     *   <li>숫자 → 열거형 순번 ({@code "result":1}): {@code FAIL_ON_NUMBERS_FOR_ENUMS}를 켠다</li>
     * </ul>
     * 정수 → {@code BigDecimal}·{@code Long}, 날짜 문자열 → {@code LocalDate}·{@code LocalDateTime}은 강제 변환이 아니라 그대로 받는다.
     * 모르는 필드(본문의 {@code shopId} 등, X8)는 지금처럼 무시한다.
     * 날짜·일시·시각 칸의 빈 문자열은 예전처럼 null(필수면 칸 오류)로 받는다.
 * 한계: 날짜·일시 칸에 배열({@code [2026,12,1]})을 보내면 JSR-310 형식으로 여전히 받는다(이 설정으로 막히지 않음, 화면은 보내지 않음).
     */
    @Bean
    public JsonMapperBuilderCustomizer strictScalarTypes() {
        return builder -> builder
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .withCoercionConfig(LogicalType.Textual, cfg -> cfg
                .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
            // 날짜·일시·시각 칸의 빈 문자열은 지금처럼 null로 받는다 — 필수 칸이면 @NotNull 칸 오류(「필수 입력입니다.」, 08-08 71 등)가
            // 그대로 나게 (API-1 전과 같은 응답, 계약 점검 지적). 타입 불일치(숫자 → 날짜)는 위 설정대로 막힌다.
            .withCoercionConfig(LogicalType.DateTime, cfg -> cfg.setCoercion(CoercionInputShape.EmptyString, CoercionAction.AsNull))
            .enable(EnumFeature.FAIL_ON_NUMBERS_FOR_ENUMS);
    }
}
