package com.wanted.chagok.domain.customer.repository;

import com.wanted.chagok.domain.customer.entity.CustomerConsentHistory;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CustomerConsentHistoryRepository extends JpaRepository<CustomerConsentHistory, Long> {

    /** 고객 한 명의 동의 이력, 최신순(같은 시각이면 나중에 쌓은 행이 먼저). 정비소 조건은 항상 함께 건다. */
    List<CustomerConsentHistory> findByShopIdAndCustomerIdOrderByChangedAtDescIdDesc(long shopId, long customerId);
}
