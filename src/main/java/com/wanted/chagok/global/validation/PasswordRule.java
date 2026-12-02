package com.wanted.chagok.global.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 새 비밀번호·임시 비밀번호 규칙 (08 8.1 「공통 입력 규칙」, 05 11장): 8~20자, 공백을 뺀 ASCII 출력 문자({@code !}~{@code ~})만, 영문 1자
 * 이상·숫자 1자 이상·특수문자(ASCII 문장부호 32자) 1자 이상. 대·소문자를 따로 요구하지 않는다. 길이는 문자 수다.
 * 24 {@code newPassword}, 26·32 {@code temporaryPassword}, 35·51 {@code temporaryPassword}가 같은 규칙을 쓴다 — 규칙은
 * {@link PasswordRuleValidator} 한 곳에만 있다. 기존 계정 로그인(01·02)과 현재 비밀번호(24)에는 적용하지 않는다(시연 {@code 1234}, D-44).
 *
 * <p>{@code null}은 이 제약이 보지 않는다(필수 여부는 {@code @NotNull}). 어긋나도 응답·로그·{@code fieldErrors}에 값을 넣지 않는다.
 */
@Documented
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = PasswordRuleValidator.class)
public @interface PasswordRule {

    // 08 8.1 「공통 입력 규칙」·09 S-01 문구(chagok-docs#288). 24·26·32·35·51의 {@code fieldErrors[].reason}이 모두 이 문구다.
    String message() default "영문·숫자·특수문자를 모두 포함하여 8~20자로 입력해 주세요.";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
