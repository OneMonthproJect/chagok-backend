package com.wanted.chagok.domain.contact.repository;

import com.wanted.chagok.domain.contact.entity.ContactLog;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 연락 기록. 정비소 데이터이므로 모든 조회에 {@code shopId} 조건이 들어간다 (CONVENTIONS 4장, 07 I-3). */
public interface ContactLogRepository extends JpaRepository<ContactLog, Long> {

    /** 그 고객의 연락 기록이 하나라도 있는지 (ContactReader.existsAnyContact). */
    boolean existsByShopIdAndCustomerId(Long shopId, Long customerId);

    /**
     * 고객별 "최근 연락 시각": {@code since} 이후의 기록 가운데 가장 늦은 {@code contacted_at}. 고객마다 한 줄이고 기록이
     * 없는 고객은 나오지 않는다. 인덱스 (shop_id, customer_id, contacted_at)를 탄다 (07 4.3).
     */
    @Query("""
        select c.customerId as customerId, max(c.contactedAt) as contactedAt
        from ContactLog c
        where c.shopId = :shopId
          and c.customerId in :customerIds
          and c.contactedAt >= :since
        group by c.customerId
        """)
    List<LatestContact> findLatestContactedAtSince(@Param("shopId") Long shopId,
                                                   @Param("customerIds") Collection<Long> customerIds,
                                                   @Param("since") LocalDateTime since);

    /** {@link #findLatestContactedAtSince}의 한 행. */
    interface LatestContact {

        Long getCustomerId();

        LocalDateTime getContactedAt();
    }
}
