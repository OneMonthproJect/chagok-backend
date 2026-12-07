package com.wanted.chagok.domain.shop.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.wanted.chagok.domain.shop.entity.Shop;
import com.wanted.chagok.domain.shop.repository.ShopRepository;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.global.response.ApiResponse.FieldErrorDetail;
import java.sql.SQLIntegrityConstraintViolationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * V10 DB UNIQUE(uk_shop_brn_key)가 동시 경합에서 막은 위반(MySQL 1062)을 앱 검사와 같은 409 CONFLICT + fieldErrors brn으로 바꾸는지 본다.
 * 다른 제약 위반은 번호 중복이 아니므로 그대로 던진다. DB 없음(실제 1062는 dbTest의 v10_brnUniqueRules가 본다).
 */
class BrnDuplicateCheckTest {

    private final ShopRepository repository = mock(ShopRepository.class);
    private final BrnDuplicateCheck check = new BrnDuplicateCheck(repository);

    private static DataIntegrityViolationException violation(String key) {
        return new DataIntegrityViolationException("could not execute statement",
            new SQLIntegrityConstraintViolationException("Duplicate entry '1234567890' for key '" + key + "'", "23000", 1062));
    }

    @Test
    @DisplayName("flush가 uk_shop_brn_key에 걸리면 409 CONFLICT + fieldErrors brn(앱 검사와 같은 모양)")
    void flushBrnUniqueBecomesConflict() {
        doThrow(violation("shop.uk_shop_brn_key")).when(repository).flush();

        assertThatThrownBy(check::flushOrConflict)
            .isInstanceOfSatisfying(BusinessException.class, e -> {
                assertThat(e.code()).isEqualTo(ErrorCode.CONFLICT);
                assertThat(e.fieldErrors()).extracting(FieldErrorDetail::field).containsExactly("brn");
            });
    }

    @Test
    @DisplayName("다른 제약 위반은 번호 중복이 아니므로 그대로 던진다")
    void otherViolationIsRethrown() {
        DataIntegrityViolationException other = violation("shop.uk_something_else");
        doThrow(other).when(repository).flush();

        assertThatThrownBy(check::flushOrConflict).isSameAs(other);
    }

    @Test
    @DisplayName("32: 저장(INSERT)이 uk_shop_brn_key에 걸려도 409이고, 걸리지 않으면 저장한 정비소를 돌려주고 flush한다")
    void saveOrConflict() {
        Shop shop = Shop.open("차곡", "02-000-0000", "1234567890", "서울", 1L);
        when(repository.save(shop)).thenReturn(shop);

        assertThat(check.saveOrConflict(shop)).isSameAs(shop);
        verify(repository).flush();

        Shop second = Shop.open("차곡2", "02-000-0001", "1234567890", "서울", 1L);
        when(repository.save(second)).thenThrow(violation("shop.uk_shop_brn_key"));
        assertThatThrownBy(() -> check.saveOrConflict(second))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.CONFLICT));
    }
}
