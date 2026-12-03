package com.wanted.chagok.domain.customer.repository;

import com.wanted.chagok.domain.customer.api.VehicleSummary;
import com.wanted.chagok.domain.customer.entity.Vehicle;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 모든 조회에 {@code shopId}가 들어간다 (08 0.1, 07 I-3). */
public interface VehicleRepository extends JpaRepository<Vehicle, Long> {

    Optional<Vehicle> findByIdAndShopId(Long id, long shopId);

    /** 재방문 집계(F-STAT-01)용: 그 정비소 차량 전부. */
    List<Vehicle> findByShopId(long shopId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Vehicle> findForUpdateByIdAndShopId(Long id, long shopId);

    /**
     * 고객 비활성화·삭제 때 그 고객의 차량을 id 오름차순으로 잠가 읽는다(잠금 순서: 차량 → 고객).
     * 인덱스를 {@code idx_vehicle_shop_id_customer_id}로 고정한다. MySQL이 {@code uk_vehicle_shop_id_id}를 고르면 그 인덱스 행을 먼저 잡고
     * PRIMARY 행을 기다리는데, 예약 등록(16)은 PRIMARY 행을 먼저 잡고 예약 insert의 외래키 검사로 {@code uk_vehicle_shop_id_id}를 기다려
     * 서로 막혀 데드락(500)이 났다. 이 쿼리는 uk를 잡지 않으므로 그 순환이 없다.
     */
    @Query(value = """
        select * from vehicle force index (idx_vehicle_shop_id_customer_id)
        where shop_id = :shopId and customer_id = :customerId
        order by id for update
        """, nativeQuery = true)
    List<Vehicle> findForUpdateByShopIdAndCustomerIdOrderByIdAsc(@Param("shopId") long shopId, @Param("customerId") long customerId);

    List<Vehicle> findByShopIdAndCustomerIdInOrderByIdAsc(long shopId, Collection<Long> customerIds);

    /** 차량 여러 대의 차량·고객 요약을 한 번에 (CustomerReader.findVehicleSummaries). */
    @Query("""
        select new com.wanted.chagok.domain.customer.api.VehicleSummary(v.id, v.plateNumber, c.id, c.name, c.phone, c.consent)
        from Vehicle v join Customer c on c.shopId = v.shopId and c.id = v.customerId
        where v.shopId = :shopId and v.id in :vehicleIds
        """)
    List<VehicleSummary> findSummaries(@Param("shopId") long shopId, @Param("vehicleIds") Collection<Long> vehicleIds);

    /** 운영 브리핑(04): 그 차량들 중 활성 고객의 활성 차량 요약 (CustomerReader.findWorkableVehicleSummaries). */
    @Query("""
        select new com.wanted.chagok.domain.customer.api.VehicleSummary(v.id, v.plateNumber, c.id, c.name, c.phone, c.consent)
        from Vehicle v join Customer c on c.shopId = v.shopId and c.id = v.customerId
        where v.shopId = :shopId and v.id in :vehicleIds
          and c.status = com.wanted.chagok.domain.customer.api.CustomerStatus.ACTIVE and v.active = true
        """)
    List<VehicleSummary> findWorkableSummaries(@Param("shopId") long shopId, @Param("vehicleIds") Collection<Long> vehicleIds);

    /** 안내 수신에 동의한 고객의 차량 전체, id 오름차순 (CustomerReader.findConsentedVehicles, API 14). */
    @Query("""
        select new com.wanted.chagok.domain.customer.api.VehicleSummary(v.id, v.plateNumber, c.id, c.name, c.phone, c.consent)
        from Vehicle v join Customer c on c.shopId = v.shopId and c.id = v.customerId
        where v.shopId = :shopId and c.consent = true and c.status = com.wanted.chagok.domain.customer.api.CustomerStatus.ACTIVE
          and v.active = true
        order by v.id
        """)
    List<VehicleSummary> findConsentedSummaries(@Param("shopId") long shopId);
}
