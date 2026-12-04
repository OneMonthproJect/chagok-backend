package com.wanted.chagok.domain.shop.repository;

import com.wanted.chagok.domain.shop.entity.ShopBusinessHours;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 요일별 운영시간. 정비소 데이터이므로 모든 조회에 {@code shopId} 조건이 들어간다 (CONVENTIONS 4장, 07 I-3). */
public interface ShopBusinessHoursRepository extends JpaRepository<ShopBusinessHours, Long> {

    /** 그 정비소의 요일 행(0개 = 미설정, 7개 = 설정). 요일 순서는 호출하는 쪽이 {@code DayOfWeek}로 맞춘다 */
    List<ShopBusinessHours> findByShopId(Long shopId);

    /** 판정용 값만(관리 엔티티가 아님 — {@link HoursRow}). 같은 트랜잭션에서도 늘 DB의 커밋된 값을 읽는다 */
    @Query("select new com.wanted.chagok.domain.shop.repository.HoursRow(h.weekday, h.closed, h.openTime, h.closeTime,"
        + " h.breakStart, h.breakEnd) from ShopBusinessHours h where h.shopId = :shopId")
    List<HoursRow> findRowsByShopId(@Param("shopId") Long shopId);
}
