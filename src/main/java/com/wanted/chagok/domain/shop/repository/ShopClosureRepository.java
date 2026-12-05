package com.wanted.chagok.domain.shop.repository;

import com.wanted.chagok.domain.shop.entity.ShopClosure;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** 임시 휴무일. 정비소 데이터이므로 모든 조회에 {@code shopId} 조건이 들어간다 (CONVENTIONS 4장, 07 I-3). */
public interface ShopClosureRepository extends JpaRepository<ShopClosure, Long> {

    /** 그날 이후(그날 포함) 임시 휴무, 날짜순 (69 {@code closures}, 67 {@code today}, 운영시간 판정) */
    List<ShopClosure> findByShopIdAndClosureDateGreaterThanEqualOrderByClosureDateAsc(Long shopId, LocalDate from);

    Optional<ShopClosure> findByShopIdAndClosureDate(Long shopId, LocalDate date);

    boolean existsByShopIdAndClosureDate(Long shopId, LocalDate date);

    /** 기간 안(양 끝 포함) 임시 휴무 — 지난 날짜도 지울 수 없어 그대로 이력이다 (API 58) */
    List<ShopClosure> findByShopIdAndClosureDateBetween(Long shopId, LocalDate from, LocalDate to);
}
