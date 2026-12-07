package com.wanted.chagok.domain.maintenance.repository;

import com.wanted.chagok.domain.maintenance.entity.MaintenanceRecord;
import com.wanted.chagok.domain.maintenance.entity.RecordType;
import java.time.LocalDate;
import java.util.Collection;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 모든 조회에 {@code shopId}가 들어간다 (08 0.1, 07 I-3). */
public interface MaintenanceRecordRepository extends JpaRepository<MaintenanceRecord, Long> {

    /** 한 차량의 기록 전부 (API 11 방문 묶음의 재료). */
    List<MaintenanceRecord> findByShopIdAndVehicleId(long shopId, long vehicleId);

    /**
     * API 55 방문 한 건의 기록 행 (chagok-docs#317 03-3). 같은 정비소의 다른 차량 방문이면 비어 있다(404, X14 확장).
     * 읽기 전용이라 잠그지 않는다 — 37의 {@link #findByShopIdAndVisitKeyOrderByIdAsc}(FOR UPDATE)는 쓰지 않는다.
     */
    List<MaintenanceRecord> findByShopIdAndVehicleIdAndVisitKey(long shopId, long vehicleId, String visitKey);

    /** 차량 여러 대의 기록을 한 번에 (MaintenanceReader.findRecordsByVehicle, N+1 방지). */
    List<MaintenanceRecord> findByShopIdAndVehicleIdIn(long shopId, Collection<Long> vehicleIds);

    /**
     * {@link #findByShopIdAndVehicleIdIn}과 같은 행을 엔티티 대신 필요한 칸만 읽는다 (MaintenanceReader.findRecordsByVehicle).
     * 읽기 전용 화면(재점검 대상·홈·운영 분석)이 정비소 기록 전부를 읽는 경로라 엔티티 생성·영속성 컨텍스트 등록을 하지 않는다(영역 1).
     * 결과는 record(생성자 식)로 받는다 — 인터페이스 프로젝션은 행마다 프록시를 만들어 수만 행에서 오히려 느렸다(실측, 개선 스터디 트러블슈팅).
     */
    @Query("""
        select new com.wanted.chagok.domain.maintenance.repository.MaintenanceRecordRow(
               r.id, r.vehicleId, r.serviceItemId, r.recordDate, r.mileage, r.recordType, r.createdAt, r.memo, r.inspectResult)
        from MaintenanceRecord r
        where r.shopId = :shopId and r.vehicleId in :vehicleIds
        """)
    List<MaintenanceRecordRow> findRowsByVehicleIds(@Param("shopId") long shopId, @Param("vehicleIds") Collection<Long> vehicleIds);

    /**
     * 차량들의 방문 한 건당 한 행 (MaintenanceReader.findVisitDates). 방문 = (차량, {@code visit_key}) 묶음이고, 파생 값은 기록 행을 모두 읽어
     * 메모리에서 묶던 {@code VisitGroup}과 같은 정의로 DB가 계산한다:
     * 방문일 = 외부가 아닌 기록의 가장 늦은 기록일(외부만 있는 방문이면 null → 호출하는 쪽이 뺀다, 05 POL-45),
     * 저장 시각 = 묶음 기록의 가장 늦은 {@code created_at}, 마지막 기록 id = 묶음 기록의 가장 큰 id (같은 날 방문의 정렬 기준, 08 11).
     */
    @Query("""
        select new com.wanted.chagok.domain.maintenance.repository.MaintenanceVisitRow(
               r.vehicleId, max(case when r.recordType <> :external then r.recordDate else null end), max(r.createdAt), max(r.id))
        from MaintenanceRecord r
        where r.shopId = :shopId and r.vehicleId in :vehicleIds
        group by r.vehicleId, r.visitKey
        """)
    List<MaintenanceVisitRow> findVisitRows(@Param("shopId") long shopId, @Param("vehicleIds") Collection<Long> vehicleIds,
                                            @Param("external") RecordType external);

    /** 차량들의 기록이 하나라도 있는지 (MaintenanceReader.existsAnyRecord). */
    boolean existsByShopIdAndVehicleIdIn(long shopId, Collection<Long> vehicleIds);

    /** API 37·38: 정비소 소유 기록 한 건. 없거나 남의 정비소 기록이면 비어 있다(404, X14). */
    Optional<MaintenanceRecord> findByShopIdAndId(long shopId, long id);

    /**
     * API 37: 같은 방문의 기록 행을 모두 잠그고(SELECT ... FOR UPDATE, id 순서로 잠가 교착을 막는다) 최신 값으로 읽는다.
     * 같은 방문의 두 기록을 동시에 같은 항목으로 바꾸는 요청이 둘 다 중복 검사를 통과하지 못하게 한다 (H7, DB에는 이 중복을 막는 제약이 없다).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    List<MaintenanceRecord> findByShopIdAndVisitKeyOrderByIdAsc(long shopId, String visitKey);

    /** 운영 분석(04): 기록일이 기간 안인 기록을 항목·구분별로 센다. */
    @Query("""
        select r.serviceItemId as itemId, r.recordType as type, count(r) as cnt
        from MaintenanceRecord r
        where r.shopId = :shopId and r.recordDate >= :from and r.recordDate <= :to
        group by r.serviceItemId, r.recordType
        """)
    List<ItemTypeCount> countByItemAndType(@Param("shopId") long shopId, @Param("from") LocalDate from, @Param("to") LocalDate to);

    /** {@link #countByItemAndType}의 한 행. */
    interface ItemTypeCount {

        Long getItemId();

        RecordType getType();

        Long getCnt();
    }
}
