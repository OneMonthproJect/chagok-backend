package com.wanted.chagok.domain.contact.repository;

import java.util.Optional;
import com.wanted.chagok.domain.contact.entity.ContactLog;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 연락 기록. 정비소 데이터이므로 모든 조회에 {@code shopId} 조건이 들어간다 (CONVENTIONS 4장, 07 I-3). */
public interface ContactLogRepository extends JpaRepository<ContactLog, Long> {

    /** 그 고객의 연락 기록이 하나라도 있는지 (ContactReader.existsAnyContact). */
    boolean existsByShopIdAndCustomerId(Long shopId, Long customerId);

    /**
     * 그 고객의 연락 기록 memo를 비운다(익명화 49). 기록은 수정하지 않는다는 규칙(Entity의 {@code updatable = false})의 유일한 예외라
     * Entity를 바꾸지 않고 한 번의 UPDATE로 한다. 결과·연락일·기록 계정은 건드리지 않는다.
     */
    // clearAutomatically: 이 호출이 영속성 컨텍스트 전체를 비운다. 호출한 트랜잭션에서 읽어 둔 엔티티는 이후 분리 상태가 되므로,
    // 익명화(RetentionService.anonymize)처럼 그 트랜잭션의 마지막에 불러야 한다.
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update ContactLog c set c.memo = null where c.shopId = :shopId and c.customerId = :customerId and c.memo is not null")
    int clearMemos(@Param("shopId") Long shopId, @Param("customerId") Long customerId);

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

    /** 그 정비소의 연락 기록 한 건(예약 연결, P2-E2 3단계) — 다른 정비소 id면 빈 값(격리) */
    Optional<ContactLog> findByIdAndShopId(Long id, Long shopId);

    /** 운영 집계(04): 연락 시각이 기간 안인 기록 전부, 연락 시각 순. */
    @Query("""
        select c from ContactLog c
        where c.shopId = :shopId and c.contactedAt >= :from and c.contactedAt < :toExclusive
        order by c.contactedAt asc, c.id asc
        """)
    List<ContactLog> findInPeriod(@Param("shopId") Long shopId, @Param("from") LocalDateTime from,
                                  @Param("toExclusive") LocalDateTime toExclusive);

    /** {@link #findLatestContactedAtSince}의 한 행. */
    interface LatestContact {

        Long getCustomerId();

        LocalDateTime getContactedAt();
    }
}
