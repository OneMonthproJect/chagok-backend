package com.wanted.chagok.global.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import jakarta.validation.ReportAsSingleViolation;
import jakarta.validation.constraints.Pattern;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 새로 만드는 계정의 로그인 아이디 규칙 (08 8.1 「공통 입력 규칙」, D-60): 6~20자, 영문 소문자로 시작하고 소문자·숫자·밑줄만.
 * 26 정비사 {@code loginId}, 32 {@code owner.loginId}가 같은 규칙을 쓴다 — 정규식은 여기 한 곳에만 있다. 기존 계정 로그인(01·02)에는
 * 적용하지 않는다(시연 아이디·{@code 1234} 비밀번호, D-44). 중복(409 {@code CONFLICT})은 이 제약이 아니라 서비스가 본다.
 *
 * <p>{@code null}은 이 제약이 보지 않는다(필수 여부는 {@code @NotNull}).
 */
@Documented
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = {})
@ReportAsSingleViolation
@Pattern(regexp = "^[a-z][a-z0-9_]{5,19}$")
public @interface LoginIdRule {

    String message() default "6~20자, 영문 소문자로 시작하고 소문자·숫자·밑줄만 쓸 수 있습니다.";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
