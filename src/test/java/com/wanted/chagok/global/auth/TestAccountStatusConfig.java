package com.wanted.chagok.global.auth;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * {@code SecurityConfig}를 {@code @Import}하는 WebMvcTest용 계정 상태 판정 스텁 (08 0.6, 11 3.3.1, chagok-backend#151 형상관리 조건 ②).
 * {@code SecurityConfig}는 {@link AccountStatusReader} 빈이 있어야 뜨는데 이 테스트들은 account 도메인을 올리지 않는다. 그래서 <b>한 곳</b>에서
 * 항상 {@link AccountStatus#OK}를 돌려주는 스텁을 준다(테스트마다 따로 만들지 않는다). 계정 상태 확인을 끄는 것이 아니라 "이 테스트의 관심사가
 * 아니다"라는 뜻이고, 상태별 응답은 {@code AccountStatusFilterTest}와 DB 테스트가 본다.
 */
@TestConfiguration
public class TestAccountStatusConfig {

    @Bean
    public AccountStatusReader accountStatusReader() {
        return staffId -> AccountStatus.OK;
    }
}
