package com.wanted.chagok.domain.part.repository;

import com.wanted.chagok.domain.part.entity.Part;
import com.wanted.chagok.domain.part.entity.PartCategory;
import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 부품. 정비소 데이터이므로 모든 조회에 {@code shopId} 조건이 들어간다 (CONVENTIONS 4장, 07 I-3). */
public interface PartRepository extends JpaRepository<Part, Long> {

    Optional<Part> findByIdAndShopId(Long id, Long shopId);

    /** 입출고(81) — 행을 잠가 읽는다. 동시에 두 출고가 와도 현재고가 음수가 되지 않는다(계약 3장). 정비 차감(2차)도 같은 행을 잠근다 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Part p where p.id = :id and p.shopId = :shopId")
    Optional<Part> findForUpdate(@Param("id") Long id, @Param("shopId") Long shopId);

    /**
     * 값이 그대로인 사람의 변경(81 현재고와 같은 실사 조정)에서 version만 올린다(빈칸 확정 14). 값이 같으면 Hibernate가 UPDATE를 하지 않아
     * {@code @Version}이 오르지 않기 때문이다. 호출한 쪽은 이미 행을 잠갔고, 끝나면 엔티티를 다시 읽어야 한다(벌크 UPDATE는 영속성 컨텍스트를 거치지 않음).
     */
    @Modifying(flushAutomatically = true)
    @Query("update Part p set p.version = p.version + 1 where p.id = :id and p.shopId = :shopId")
    int bumpVersion(@Param("id") Long id, @Param("shopId") Long shopId);

    /**
     * 정비 사용 차감·보정(2차 12·84) — 여러 부품 행을 <b>id 오름차순으로</b> 잠가 읽는다. 두 방문이 같은 부품들을 다른 순서로 보내도
     * 잠그는 순서가 같아 교착이 생기지 않는다. 다른 정비소 id는 빠진다(호출한 쪽이 개수로 404를 판정).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    List<Part> findByShopIdAndIdInOrderByIdAsc(Long shopId, Collection<Long> ids);

    /** 83: 잠그지 않고 읽는다(방문에 쓴 부품의 품번·이름·단위). 다른 정비소 id는 빠진다. */
    List<Part> findByShopIdAndIdIn(Long shopId, Collection<Long> ids);

    /**
     * 정비 사용(12·84)의 현재고·마지막 사용 시각 반영 — <b>{@code version}을 올리지 않는다</b>(확정값 4: 사람이 바꾸는 78~81만 올림.
     * 그래야 정비사가 부품을 쓸 때마다 사장이 열어 둔 S-14 수정·입출고가 409가 되지 않는다). JPQL 벌크 갱신은 {@code @Version}을
     * 건드리지 않는다. 호출 전에 {@link #findByShopIdAndIdInOrderByIdAsc}로 행을 잠가 둔 트랜잭션 안에서만 쓴다(증감은 잠근 값 기준).
     * 이 호출 뒤 같은 트랜잭션의 영속성 컨텍스트에 있는 {@code Part}는 옛 값이다 — 다시 읽지 않는다.
     */
    @Modifying(flushAutomatically = true)
    @Query("""
        update Part p set p.currentQuantity = :quantity, p.lastUsedAt = :lastUsedAt, p.updatedAt = :now
        where p.id = :id and p.shopId = :shopId
        """)
    int applyUsage(@Param("shopId") Long shopId, @Param("id") Long id, @Param("quantity") BigDecimal quantity,
                   @Param("lastUsedAt") LocalDateTime lastUsedAt, @Param("now") LocalDateTime now);

    /** 품번 중복(정비소 안, 대소문자 무시 — 칼럼 정렬 규칙이 대소문자를 무시하고, 비교 값도 소문자로 맞춘다). 수정(78)은 자기 행을 뺀다 */
    @Query("""
        select count(p) > 0 from Part p
        where p.shopId = :shopId and lower(p.partNo) = lower(:partNo) and (:exceptId is null or p.id <> :exceptId)
        """)
    boolean existsPartNo(@Param("shopId") Long shopId, @Param("partNo") String partNo, @Param("exceptId") Long exceptId);

    /**
     * 75 목록: 활성 여부·분류·재고 상태·검색어(품번·이름·제조사 부분 일치, 대소문자 무시)로 거르고 이름 → id 오름차순.
     * 재고 상태 경계는 {@code StockStatus.of}와 같다(OUT = 0, LOW = 0 &lt; 현재고 ≤ 안전재고이고 안전재고 &gt; 0, OK = 그 밖).
     * {@code pattern}은 서비스가 {@code !}로 이스케이프한 {@code %…%}(소문자)이고, 없으면 null.
     */
    @Query(value = """
        select p from Part p
        where p.shopId = :shopId
          and p.active = :active
          and (:category is null or p.category = :category)
          and (:pattern is null
               or lower(p.partNo) like :pattern escape '!'
               or lower(p.name) like :pattern escape '!'
               or lower(p.manufacturer) like :pattern escape '!')
          and (:stock is null
               or (:stock = 'OUT' and p.currentQuantity = 0)
               or (:stock = 'LOW' and p.currentQuantity > 0 and p.safetyQuantity > 0
                   and p.currentQuantity <= p.safetyQuantity)
               or (:stock = 'OK' and p.currentQuantity > 0
                   and (p.safetyQuantity = 0 or p.currentQuantity > p.safetyQuantity)))
        order by p.name asc, p.id asc
        """,
        countQuery = """
        select count(p) from Part p
        where p.shopId = :shopId
          and p.active = :active
          and (:category is null or p.category = :category)
          and (:pattern is null
               or lower(p.partNo) like :pattern escape '!'
               or lower(p.name) like :pattern escape '!'
               or lower(p.manufacturer) like :pattern escape '!')
          and (:stock is null
               or (:stock = 'OUT' and p.currentQuantity = 0)
               or (:stock = 'LOW' and p.currentQuantity > 0 and p.safetyQuantity > 0
                   and p.currentQuantity <= p.safetyQuantity)
               or (:stock = 'OK' and p.currentQuantity > 0
                   and (p.safetyQuantity = 0 or p.currentQuantity > p.safetyQuantity)))
        """)
    Page<Part> search(@Param("shopId") Long shopId, @Param("active") boolean active,
                      @Param("category") PartCategory category, @Param("pattern") String pattern,
                      @Param("stock") String stock, Pageable pageable);
}
