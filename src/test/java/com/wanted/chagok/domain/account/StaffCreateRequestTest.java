package com.wanted.chagok.domain.account;

import static org.assertj.core.api.Assertions.assertThat;

import com.wanted.chagok.domain.account.dto.StaffCreateRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** API 26 요청 이름 검증 (08 8.1 26·32): 앞뒤 공백을 뺀 1~50자, 32 {@code owner.name}과 같은 규칙·문구. DB 없음. */
class StaffCreateRequestTest {

    private static final Validator VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();

    private Map<String, List<String>> violations(String name) {
        Set<ConstraintViolation<StaffCreateRequest>> set =
            VALIDATOR.validate(new StaffCreateRequest("mech_new01", name, "Temp#1234"));
        return set.stream().collect(Collectors.groupingBy(v -> v.getPropertyPath().toString(),
            Collectors.mapping(ConstraintViolation::getMessage, Collectors.toList())));
    }

    @Test
    @DisplayName("name: 앞뒤 공백을 빼고 저장한다 — 「  정비사  」는 「정비사」")
    void nameIsStripped() {
        assertThat(new StaffCreateRequest("mech_new01", "  정비사  ", "Temp#1234").name()).isEqualTo("정비사");
        assertThat(violations("  정비사  ")).isEmpty();
    }

    @Test
    @DisplayName("name: 없음·빈 값·공백만이면 「필수 입력입니다.」 하나만 나온다")
    void blankNameIsRequired() {
        for (String blank : new String[] {null, "", "   "}) {
            assertThat(violations(blank)).as(String.valueOf(blank)).containsEntry("name", List.of("필수 입력입니다."));
        }
    }

    @Test
    @DisplayName("name: 공백을 뺀 50자는 통과, 51자는 「1~50자로 입력해 주세요.」 — 앞뒤 공백은 길이에 세지 않는다")
    void nameLength() {
        String fifty = "가".repeat(50);
        assertThat(violations("  " + fifty + "  ")).doesNotContainKey("name");
        assertThat(violations(fifty + "가")).containsEntry("name", List.of("1~50자로 입력해 주세요."));
    }
}
