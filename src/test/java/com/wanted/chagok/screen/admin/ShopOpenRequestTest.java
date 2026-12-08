package com.wanted.chagok.screen.admin;

import static org.assertj.core.api.Assertions.assertThat;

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

/** API 32 요청 검증 (08 8.1 32, L1~L4): 칸마다 문구 하나, {@code owner} 안은 점 경로, 앞뒤 공백은 뺀 값으로 본다. DB 없음. */
class ShopOpenRequestTest {

    private static final Validator VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();

    private ShopOpenRequest request(String name, String phone, String brn, String address, String loginId, String ownerName, String password) {
        return new ShopOpenRequest(name, phone, brn, address, new ShopOpenRequest.Owner(loginId, ownerName, password));
    }

    private ShopOpenRequest valid() {
        return request("새길카센터", "02-0000-0003", "123-45-67890", "서울시 새길구 새길로 1", "owner_new01", "정사장", "Temp#1234");
    }

    /** field → 문구 목록. */
    private Map<String, List<String>> violations(ShopOpenRequest request) {
        Set<ConstraintViolation<ShopOpenRequest>> set = VALIDATOR.validate(request);
        return set.stream().collect(Collectors.groupingBy(v -> v.getPropertyPath().toString(),
            Collectors.mapping(ConstraintViolation::getMessage, Collectors.toList())));
    }

    @Test
    @DisplayName("08 32 예시 값은 통과한다")
    void exampleIsValid() {
        assertThat(violations(valid())).isEmpty();
    }

    @Test
    @DisplayName("brn: 하이픈을 뺀 숫자 10자리만 — 하이픈 위치는 상관없고, 9·11자리·문자 섞임은 거절")
    void brnRule() {
        for (String ok : List.of("123-45-67890", "1234567890", "-1234567890-", " 123-45-67890 ")) {
            assertThat(violations(request("정비소", "02-0000-0003", ok, "주소", "owner_new01", "정사장", "Temp#1234")))
                .as(ok).doesNotContainKey("brn");
        }
        for (String bad : List.of("123-45-6789", "123-45-678901", "123-45-6789a", "123 45 67890", "abcdefghij")) {
            assertThat(violations(request("정비소", "02-0000-0003", bad, "주소", "owner_new01", "정사장", "Temp#1234")).get("brn"))
                .as(bad).containsExactly("사업자등록번호는 숫자 10자리로 입력해 주세요.");
        }
    }

    @Test
    @DisplayName("brn·shopAddress: 없음·빈 값·공백만이면 「필수 입력입니다.」 하나만 나온다")
    void blankGivesOnlyRequiredMessage() {
        for (String blank : new String[] {null, "", "   "}) {
            Map<String, List<String>> v = violations(request("정비소", "02-0000-0003", blank, blank, "owner_new01", "정사장", "Temp#1234"));
            assertThat(v.get("brn")).as("brn=" + blank).containsExactly("필수 입력입니다.");
            assertThat(v.get("shopAddress")).as("shopAddress=" + blank).containsExactly("필수 입력입니다.");
        }
    }

    @Test
    @DisplayName("shopAddress: 공백을 뺀 뒤 200자까지, 201자는 거절")
    void addressLength() {
        String max = "가".repeat(200);
        assertThat(violations(request("정비소", "02-0000-0003", "1234567890", " " + max + " ", "owner_new01", "정사장", "Temp#1234")))
            .doesNotContainKey("shopAddress");
        assertThat(violations(request("정비소", "02-0000-0003", "1234567890", max + "가", "owner_new01", "정사장", "Temp#1234")).get("shopAddress"))
            .containsExactly("200자 이하로 입력해 주세요.");
    }

    @Test
    @DisplayName("정비소 name·owner.name: 공백을 뺀 1~50자, phone: 숫자·하이픈만 9~20자")
    void nameAndPhone() {
        assertThat(violations(request("가".repeat(50), "02-000-0000", "1234567890", "주소", "owner_new01", "가".repeat(50), "Temp#1234"))).isEmpty();

        Map<String, List<String>> v = violations(request("가".repeat(51), "02-000", "1234567890", "주소", "owner_new01", "나".repeat(51), "Temp#1234"));
        assertThat(v.get("name")).containsExactly("1~50자로 입력해 주세요.");
        assertThat(v.get("phone")).containsExactly("숫자와 하이픈만 9~20자로 입력해 주세요.");
        assertThat(v.get("owner.name")).containsExactly("1~50자로 입력해 주세요.");

        assertThat(violations(request("정비소", "02-0000-000a", "1234567890", "주소", "owner_new01", "정사장", "Temp#1234")).get("phone"))
            .containsExactly("숫자와 하이픈만 9~20자로 입력해 주세요.");
        assertThat(violations(request("   ", "", "1234567890", "주소", "owner_new01", "   ", "Temp#1234")))
            .containsEntry("name", List.of("필수 입력입니다."))
            .containsEntry("phone", List.of("필수 입력입니다."))
            .containsEntry("owner.name", List.of("필수 입력입니다."));
    }

    @Test
    @DisplayName("owner.loginId·temporaryPassword: 26과 같은 규칙, 어긋난 칸 이름은 owner.loginId처럼 점 경로 (L2·L4)")
    void ownerAccountRules() {
        assertThat(violations(request("정비소", "02-0000-0003", "1234567890", "주소", "abcdef", "정사장", "Abcdef1!"))).isEmpty();
        // 경계: 아이디 20자·비밀번호 20자는 정상, 비밀번호 21자는 비밀번호 칸만 걸린다
        assertThat(violations(request("정비소", "02-0000-0003", "1234567890", "주소", "a".repeat(20), "정사장", "Abcdefg1!" + "x".repeat(11))))
            .isEmpty();
        assertThat(violations(request("정비소", "02-0000-0003", "1234567890", "주소", "a".repeat(20), "정사장", "Abcdefg1!" + "x".repeat(12))))
            .containsOnlyKeys("owner.temporaryPassword");

        for (String badId : List.of("abcde", "a".repeat(21), "Owner_new01", "1owner_new", "_owner_new", "owner-new01", "owner new01", "정사장아이디입니다")) {
            assertThat(violations(request("정비소", "02-0000-0003", "1234567890", "주소", badId, "정사장", "Temp#1234")))
                .as(badId).containsEntry("owner.loginId", List.of("6~20자, 영문 소문자로 시작하고 소문자·숫자·밑줄만 쓸 수 있습니다."));
        }
        for (String badPw : List.of("Abc1!ab", "Abcdefg1!" + "x".repeat(12), "abcdefgh1", "12345678!", "Abcdefgh!", "Abc 1234!", "비밀번호1234!")) {
            assertThat(violations(request("정비소", "02-0000-0003", "1234567890", "주소", "owner_new01", "정사장", badPw)))
                .as(badPw).containsKey("owner.temporaryPassword");
        }
    }

    @Test
    @DisplayName("owner가 없으면 「필수 입력입니다.」")
    void ownerRequired() {
        ShopOpenRequest noOwner = new ShopOpenRequest("정비소", "02-0000-0003", "1234567890", "주소", null);
        assertThat(violations(noOwner)).containsEntry("owner", List.of("필수 입력입니다."));
    }

    @Test
    @DisplayName("L16: toString에 임시 비밀번호 원문이 남지 않는다")
    void toStringHidesPassword() {
        assertThat(valid().toString()).doesNotContain("Temp#1234");
    }
}
