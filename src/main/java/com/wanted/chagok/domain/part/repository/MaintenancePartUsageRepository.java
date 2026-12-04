package com.wanted.chagok.domain.part.repository;

import com.wanted.chagok.domain.part.entity.MaintenancePartUsage;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

/** 방문에 쓴 부품(2차 12 {@code parts}·83·84). 정비소 데이터이므로 모든 조회에 {@code shopId} 조건이 들어간다 (07 I-3). */
// LIMIT: 1차에서는 부르는 곳이 없다 — 2차(83 조회·84 교체)가 쓴다
public interface MaintenancePartUsageRepository extends JpaRepository<MaintenancePartUsage, Long> {

    /** 83: 한 방문의 사용 부품, 부품 id 오름차순 */
    List<MaintenancePartUsage> findByShopIdAndVisitKeyOrderByPartIdAsc(Long shopId, String visitKey);
}
