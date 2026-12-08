package com.wanted.chagok.domain.shop;

import static org.assertj.core.api.Assertions.assertThat;

import com.wanted.chagok.domain.shop.dto.ShopInfoUpdateRequest;
import com.wanted.chagok.screen.admin.dto.ShopOpenRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** API 54 요청 검증 (chagok-docs#301): 네 칸 모두 필수, 규칙·문구·공백 제거가 32 개설과 같다. DB 없음. */
class ShopInfoUpdateRequestTest {

    private static final Validator VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();

    private static <T> Map<String, List<String>> violations(T request) {
        Set<ConstraintViolation<T>> set = VALIDATOR.validate(request);
        return set.stream().collect(Collectors.groupingBy(v -> v.getPropertyPath().toString(),
            Collectors.mapping(ConstraintViolation::getMessage, Collectors.toList())));
    }

    @Test
    @DisplayName("계약 예시 값은 통과하고, 앞뒤 공백은 뺀 값으로 받는다")
    void exampleIsValidAndTrimmed() {
        ShopInfoUpdateRequest request = new ShopInfoUpdateRequest(" 새길카센터 ", " 02-0000-0033 ", " 123-45-67890 ", " 서울시 새길구 새길로 2 ", 0);

        assertThat(violations(request)).isEmpty();
        assertThat(request.name()).isEqualTo("새길카센터");
        assertThat(request.phone()).isEqualTo("02-0000-0033");
        assertThat(request.brn()).isEqualTo("123-45-67890");
        assertThat(request.shopAddress()).isEqualTo("서울시 새길구 새길로 2");
    }

    @Test
    @DisplayName("빈 값·공백만·없음은 네 칸과 version(D-104) 모두 「필수 입력입니다.」 하나만")
    void requiredOnly() {
        for (String blank : new String[] {null, "", "   "}) {
            Map<String, List<String>> v = violations(new ShopInfoUpdateRequest(blank, blank, blank, blank, null));
            assertThat(v).as(String.valueOf(blank)).containsOnlyKeys("name", "phone", "brn", "shopAddress", "version");
            v.values().forEach(messages -> assertThat(messages).containsExactly("필수 입력입니다."));
        }
    }

    @Test
    @DisplayName("같은 잘못된 값이면 32 개설과 같은 칸에 같은 문구가 나온다")
    void sameMessagesAs32() {
        List<String[]> cases = List.of(
            new String[] {"가".repeat(51), "02-0000-0033", "1234567890", "주소"},
            new String[] {"이름", "02-0000-00a3", "1234567890", "주소"},
            new String[] {"이름", "0200", "1234567890", "주소"},
            new String[] {"이름", "02-0000-0033", "123-45-6789", "주소"},
            new String[] {"이름", "02-0000-0033", "123 45 67890", "주소"},
            new String[] {"이름", "02-0000-0033", "1234567890", "가".repeat(201)},
            new String[] {"", " ", null, ""});
        for (String[] c : cases) {
            Map<String, List<String>> update = violations(new ShopInfoUpdateRequest(c[0], c[1], c[2], c[3], 0));
            Map<String, List<String>> open = violations(
                new ShopOpenRequest(c[0], c[1], c[2], c[3], new ShopOpenRequest.Owner("owner_new01", "정사장", "Temp#1234")));
            assertThat(update).as(java.util.Arrays.toString(c))
                .isNotEmpty()
                .isEqualTo(open);
        }
    }
}
