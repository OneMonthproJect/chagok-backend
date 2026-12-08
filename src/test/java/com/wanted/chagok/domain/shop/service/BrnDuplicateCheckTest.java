package com.wanted.chagok.domain.shop.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.wanted.chagok.domain.shop.api.ShopInfoRules;
import com.wanted.chagok.domain.shop.repository.ShopRepository;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.global.response.ApiResponse.FieldErrorDetail;
import java.sql.SQLIntegrityConstraintViolationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;

/**
 * {@link BrnDuplicateCheck#guard}: 동시 저장에서 진 요청이 DB {@code uk_shop_brn_key}(V11)에 걸리면 앱 검사와 같은 409 {@code CONFLICT}
 * + {@code fieldErrors} {@code brn}으로 바꾸고, 다른 제약 위반은 그대로 던진다 (08 32·54·68, D-104·D-107, chagok-backend#312 BE2-1).
 * 실제 MySQL 동시 저장은 {@code BrnUniqueRaceDbTest}. DB 없음.
 */
class BrnDuplicateCheckTest {

    private final BrnDuplicateCheck check = new BrnDuplicateCheck(mock(ShopRepository.class));

    /** MySQL 드라이버 → Spring 번역 모양 그대로: 가장 안쪽 원인의 메시지에 제약 이름이 있다. */
    private static DataIntegrityViolationException duplicate(String key) {
        return new DuplicateKeyException("could not execute statement",
            new SQLIntegrityConstraintViolationException("Duplicate entry '9123456789' for key '" + key + "'", "23000", 1062));
    }

    @Test
    @DisplayName("uk_shop_brn_key 위반 → 409 CONFLICT + fieldErrors brn (앱 검사의 응답과 같음, 번호는 싣지 않음)")
    void brnUniqueViolationBecomesConflict() {
        assertThatThrownBy(() -> check.guard(() -> {
            throw duplicate("shop.uk_shop_brn_key");
        })).isInstanceOfSatisfying(BusinessException.class, e -> {
            assertThat(e.code()).isEqualTo(ErrorCode.CONFLICT);
            assertThat(e.fieldErrors()).containsExactly(new FieldErrorDetail("brn", ShopInfoRules.BRN_TAKEN));
            assertThat(e.details()).isNull();
            assertThat(String.valueOf(e.getMessage())).doesNotContain("9123456789");
        });
    }

    @Test
    @DisplayName("제약 이름은 대소문자를 가리지 않는다(드라이버·서버 메시지 차이)")
    void constraintNameIsCaseInsensitive() {
        assertThatThrownBy(() -> check.guard(() -> {
            throw duplicate("SHOP.UK_SHOP_BRN_KEY");
        })).isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.CONFLICT));
    }

    @Test
    @DisplayName("다른 제약 위반(예: 아이디 UNIQUE)은 바꾸지 않고 그대로 던진다 — 08 0.3 M1 결정 A(제약 위반을 CONFLICT로 바꾸지 않음)")
    void otherConstraintIsRethrown() {
        DataIntegrityViolationException other = duplicate("staff.uk_staff_login_id");

        assertThatThrownBy(() -> check.guard(() -> {
            throw other;
        })).isSameAs(other);
    }

    @Test
    @DisplayName("저장이 성공하면 결과를 그대로 돌려준다")
    void passesResultThrough() {
        assertThat(check.guard(() -> 42L)).isEqualTo(42L);
    }
}
