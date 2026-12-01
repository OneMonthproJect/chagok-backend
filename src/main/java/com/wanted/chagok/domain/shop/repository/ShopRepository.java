package com.wanted.chagok.domain.shop.repository;

import com.wanted.chagok.domain.shop.entity.Shop;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ShopRepository extends JpaRepository<Shop, Long> {

    /** API 31: 모든 정비소(정지 포함), {@code shopId} 오름차순. 서비스 관리자 전용이라 정비소 조건이 없다(08 8.1 31). */
    List<Shop> findAllByOrderByIdAsc();
}
