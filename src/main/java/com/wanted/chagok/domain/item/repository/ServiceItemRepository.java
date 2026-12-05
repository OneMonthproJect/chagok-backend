package com.wanted.chagok.domain.item.repository;

import com.wanted.chagok.domain.item.entity.ServiceItem;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

/** 모든 조회에 {@code shopId}가 들어간다 (08 0.1, 07 I-3). */
public interface ServiceItemRepository extends JpaRepository<ServiceItem, Long> {

    List<ServiceItem> findByShopIdAndActiveTrueOrderBySortOrderAscIdAsc(long shopId);

    /** API 13: 그 정비소의 항목 전부(비활성 포함), {@code sortOrder} 순. */
    List<ServiceItem> findByShopIdOrderBySortOrderAscIdAsc(long shopId);

    /** API 27: 항목 한 개. 없거나 다른 정비소 항목은 비어 있다(I-3). */
    Optional<ServiceItem> findByIdAndShopId(long id, long shopId);

    /**
     * API 56: 그 정비소의 항목 전부(비활성 포함)를 잠그고 읽는다(SELECT ... FOR UPDATE, id 순). 같은 정비소의 추가 요청이 동시에 와도
     * 상한·이름 중복·{@code CUSTOM_n} 번호를 차례로 정하게 한다. {@code UNIQUE(shop_id, code)}는 마지막 보호다.
     * LIMIT: 방문 기록·예약 저장은 복합 FK로 이 행들에 공유 잠금을 거는데 순서가 요청 순서라, 같은 정비소에서 56과 몇 ms 안에 겹치면
     * InnoDB 교착으로 진 쪽이 500이 될 수 있다(드묾 — 56은 사장이 설정 화면에서만 부른다). UNIQUE 백업에 걸려도 409가 아니라 500이다.
     * 항목이 0개인 정비소는 행 잠금이 없지만 API 32가 늘 6행을 만든다. 교착이 실제로 보이면 shop 행 잠금(shop.api)으로 바꾼다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    List<ServiceItem> findByShopIdOrderByIdAsc(long shopId);

    /** 비활성 포함. 없거나 다른 정비소 항목은 결과에 없다. */
    List<ServiceItem> findByShopIdAndIdIn(long shopId, Collection<Long> ids);
}
