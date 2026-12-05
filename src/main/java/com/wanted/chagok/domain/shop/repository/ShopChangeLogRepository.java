package com.wanted.chagok.domain.shop.repository;

import com.wanted.chagok.domain.shop.entity.ShopChangeLog;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

/** 사업장정보 변경 이력. 추가만 한다. 이력 조회 API는 이번 범위 밖이고, 읽기는 시험과 58의 지난 날짜 운영시간 되살리기만 쓴다 */
public interface ShopChangeLogRepository extends JpaRepository<ShopChangeLog, Long> {

    List<ShopChangeLog> findByShopIdOrderByIdAsc(Long shopId);

    /** 그 칸 묶음의 이력, 저장 순서대로 (API 58 지난 날짜 운영시간 — 필드 이름 {@code businessHours.MONDAY} 등) */
    List<ShopChangeLog> findByShopIdAndFieldStartingWithOrderByIdAsc(Long shopId, String fieldPrefix);
}
