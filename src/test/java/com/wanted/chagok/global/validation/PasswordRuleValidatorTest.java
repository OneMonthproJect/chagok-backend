package com.wanted.chagok.global.validation;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 비밀번호 규칙 (08 8.1 공통 입력 규칙, 05 11장, L-시리즈): 8~20자, ASCII 출력 문자, 영문·숫자·특수문자 각 1자 이상. */
class PasswordRuleValidatorTest {

    @ParameterizedTest
    @ValueSource(strings = {"abcd123!", "Abcdefg1!Abcdefg1!Ab", "a1!bcdef"})
    void 규칙을_지키면_통과한다(String password) {
        assertThat(PasswordRuleValidator.satisfies(password)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "ab1!",                    // 8자 미만
        "abcd123!abcd123!abcd1",   // 21자
        "abcdefg!",                // 숫자 없음
        "12345678!",               // 영문 없음
        "abcd1234",                // 특수문자 없음
        "abcd 123!",               // 공백
        "abcd123!한글",            // ASCII 밖
        "abcd123!\t",              // 제어 문자
    })
    void 규칙을_어기면_거절한다(String password) {
        assertThat(PasswordRuleValidator.satisfies(password)).isFalse();
    }

    @Test
    void 경계_길이_8과_20은_통과하고_7과_21은_거절한다() {
        assertThat(PasswordRuleValidator.satisfies("aaaaaa1!")).isTrue();
        assertThat(PasswordRuleValidator.satisfies("a".repeat(18) + "1!")).isTrue();
        assertThat(PasswordRuleValidator.satisfies("aaaaa1!")).isFalse();
        assertThat(PasswordRuleValidator.satisfies("a".repeat(19) + "1!")).isFalse();
    }

    @Test
    void null은_이_제약이_보지_않는다() {
        assertThat(new PasswordRuleValidator().isValid(null, null)).isTrue();
    }
}
