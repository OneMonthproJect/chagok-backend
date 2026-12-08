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

    /**
     * 그 정비소 차량의 (차량 id, 고객 id)만 (CustomerReader.findVehicleCustomerIds). 엔티티 전체를 읽지 않는다 —
     * 대형 정비소(차량 1만 대)에서 운영 분석·브리핑이 요청마다 여러 번 부르는 경로라 두 칸만 읽는다(#298).
     */
    @Query("select new com.wanted.chagok.domain.customer.repository.VehicleCustomerId(v.id, v.customerId) from Vehicle v where v.shopId = :shopId")
    List<VehicleCustomerId> findVehicleCustomerIds(@Param("shopId") long shopId);

    /**
     * 차량번호 일부 검색에 걸린 고객 id (CustomerRepository.searchWithPlateIds의 재료). 고객마다 차량을 되묻지 않고 차량 표를 한 번만
     * 읽는다. 저장값의 공백·하이픈은 빼고 비교한다.
     */
    @Query("""
        select distinct v.customerId from Vehicle v
        where v.shopId = :shopId and replace(replace(v.plateNumber, ' ', ''), '-', '') like :pattern escape '!'
        """)
    List<Long> findCustomerIdsByPlateLike(@Param("shopId") long shopId, @Param("pattern") String pattern);

    /** 운영 분석 차량 지표(P2-E3): 그 정비소의 그 차량들(다른 정비소 id는 빠진다 — shop_id 조건). */
    List<Vehicle> findByShopIdAndIdIn(long shopId, Collection<Long> ids);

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

    /**
     * API 61 우리 정비소 등록 차종 (chagok-docs#317 issuecomment-7364602686). 행 = [model, vehicleCount, lastRegisteredAt, totalModels].
     * 익명화 고객 차량·NULL·공백 차종 제외, 비활성 포함. 차종은 컬럼 콜레이션(utf8mb4_0900_ai_ci)이 같다고 보는 값끼리 한 묶음이고,
     * 표시 글자는 묶음에서 가장 최근 등록(created_at) 차량의 값(같으면 바이너리 오름차순). 정렬: 최근 등록 내림차순 → 글자 바이너리 오름차순.
     * totalModels는 LIMIT 전에 계산되는 창 함수({@code count(*) over ()})라 대상·묶음 기준이 items와 같은 한 조회에서 나온다(0행이면 0).
     * 묶음을 SQL에 두는 근거: PM 조건 ②가 DB 콜레이션이 같다고 보는 값을 한 묶음으로 정했다(Java에서 콜레이션을 흉내 내지 않음).
     * LIMIT: 인덱스 추가 없음(PM 조건 ④, 정비소당 차량 수가 작다고 봄) / 실측이 느리면 #317 기능 기록에 적고 DB관리(softy20)에게 요청
     */
    @Query(value = """
        select m.model, m.cnt, m.last_at, count(*) over () as total from (
          select trim(v.model) as model,
                 count(*) over (partition by trim(v.model)) as cnt,
                 max(v.created_at) over (partition by trim(v.model)) as last_at,
                 row_number() over (partition by trim(v.model)
                                    order by v.created_at desc, trim(v.model) collate utf8mb4_bin asc, v.id desc) as rn
          from vehicle v join customer c on c.shop_id = v.shop_id and c.id = v.customer_id
          where v.shop_id = :shopId and c.status <> 'ANONYMIZED' and v.model is not null and trim(v.model) <> ''
        ) m
        where m.rn = 1
        order by m.last_at desc, m.model collate utf8mb4_bin asc
        limit :limit
        """, nativeQuery = true)
    List<Object[]> findModelGroups(@Param("shopId") long shopId, @Param("limit") int limit);
}
