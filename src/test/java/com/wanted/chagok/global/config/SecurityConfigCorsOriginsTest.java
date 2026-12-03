package com.wanted.chagok.global.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** CORS 허용 출처 설정값 읽기 (08 0.1, D-97, chagok-backend#201 PM 사후 리뷰). 실제 응답은 {@code SecurityHeadersProdTest}. */
class SecurityConfigCorsOriginsTest {

    @Test
    @DisplayName("쉼표로 받은 출처의 앞뒤 공백·빈 값은 버리고, 설정이 없으면 CORS를 켜지 않는다(빈 목록)")
    void trimsAndDropsEmpty() {
        assertThat(SecurityConfig.allowedOrigins(new String[] {" https://a.example ", "", "https://b.example"}))
            .containsExactly("https://a.example", "https://b.example");
        assertThat(SecurityConfig.allowedOrigins(null)).isEmpty();
    }

    @Test
    @DisplayName("모든 출처(*)·와일드카드·null 출처는 설정 실수로 보고 앱을 띄우지 않는다")
    void wildcardAndNullOriginsAreRejected() {
        for (String bad : new String[] {"*", "https://*.example", "null", "NULL"}) {
            assertThatThrownBy(() -> SecurityConfig.allowedOrigins(new String[] {"https://a.example", bad}))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(bad);
        }
    }
}
