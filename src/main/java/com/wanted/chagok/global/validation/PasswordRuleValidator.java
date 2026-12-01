package com.wanted.chagok.global.validation;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

/** {@link PasswordRule}의 판정 한 곳 (08 8.1). 비밀번호 원문은 어디에도 남기지 않는다. */
public class PasswordRuleValidator implements ConstraintValidator<PasswordRule, String> {

    static final int MIN_LENGTH = 8;
    static final int MAX_LENGTH = 20;

    @Override
    public boolean isValid(String password, ConstraintValidatorContext context) {
        return password == null || satisfies(password);
    }

    /** 단위 테스트와 다른 검사가 같은 판정을 쓰도록 공개한다. */
    public static boolean satisfies(String password) {
        int length = password.codePointCount(0, password.length());
        if (length < MIN_LENGTH || length > MAX_LENGTH) {
            return false;
        }
        boolean letter = false;
        boolean digit = false;
        boolean special = false;
        for (int i = 0; i < password.length(); i++) {
            char c = password.charAt(i);
            if (c < 0x21 || c > 0x7E) {
                return false; // 공백·한글·제어 문자·ASCII 밖은 허용하지 않는다
            }
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')) {
                letter = true;
            } else if (c >= '0' && c <= '9') {
                digit = true;
            } else {
                special = true; // 0x21~0x7E에서 영문·숫자가 아니면 ASCII 문장부호 32자 중 하나다
            }
        }
        return letter && digit && special;
    }
}
