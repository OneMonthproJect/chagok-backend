package com.wanted.chagok.domain.part.repository;

import com.wanted.chagok.domain.part.entity.StockMovement;
import java.time.LocalDateTime;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 재고 이동 이력. 추가만 한다. 정비소 데이터이므로 조회에 {@code shopId} 조건이 들어간다 (07 I-3). */
public interface StockMovementRepository extends JpaRepository<StockMovement, Long> {

    /** 82: 한 부품의 이력, 기록 시각이 {@code from} 이상 {@code toExclusive} 미만(둘 다 null이면 전체), 최신순 → id 내림차순 */
    @Query(value = """
        select m from StockMovement m
        where m.shopId = :shopId and m.partId = :partId
          and (:from is null or m.createdAt >= :from)
          and (:toExclusive is null or m.createdAt < :toExclusive)
        order by m.createdAt desc, m.id desc
        """,
        countQuery = """
        select count(m) from StockMovement m
        where m.shopId = :shopId and m.partId = :partId
          and (:from is null or m.createdAt >= :from)
          and (:toExclusive is null or m.createdAt < :toExclusive)
        """)
    Page<StockMovement> findHistory(@Param("shopId") Long shopId, @Param("partId") Long partId,
                                    @Param("from") LocalDateTime from, @Param("toExclusive") LocalDateTime toExclusive,
                                    Pageable pageable);
}
