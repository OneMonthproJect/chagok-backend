package com.wanted.chagok.global.config;

import com.wanted.chagok.global.web.SqlStatementCounter;
import org.hibernate.cfg.AvailableSettings;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 운영·관측 설정 (백엔드 개선 스터디 영역 5). 요청마다 SQL 문장 수를 세는 {@link SqlStatementCounter}를 Hibernate에 건다.
 * 개수만 세므로 쿼리 내용·바인딩 값은 남지 않는다.
 */
@Configuration
public class ObservabilityConfig {

    @Bean
    public HibernatePropertiesCustomizer sqlStatementCounterCustomizer() {
        return properties -> properties.put(AvailableSettings.STATEMENT_INSPECTOR, new SqlStatementCounter());
    }
}
