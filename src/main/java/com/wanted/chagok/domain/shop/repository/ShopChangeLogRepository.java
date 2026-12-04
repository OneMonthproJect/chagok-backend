package com.wanted.chagok.domain.shop.repository;

import com.wanted.chagok.domain.shop.entity.ShopChangeLog;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

/** 사업장정보 변경 이력. 추가만 한다. 조회 API는 이번 범위 밖이라 읽기는 시험에서만 쓴다 */
public interface ShopChangeLogRepository extends JpaRepository<ShopChangeLog, Long> {

    List<ShopChangeLog> findByShopIdOrderByIdAsc(Long shopId);
}
