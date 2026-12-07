package com.wanted.chagok.domain.reservation.repository;

import com.wanted.chagok.domain.reservation.entity.Reservation;
import com.wanted.chagok.domain.reservation.entity.ReservationStatus;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 예약 조회. 정비소 데이터이므로 모든 조회에 {@code shopId} 조건이 들어간다 (CONVENTIONS 4장, 07 I-3). */
public interface ReservationRepository extends JpaRepository<Reservation, Long> {

    /** {@code getOwned}의 바탕. 없거나 다른 정비소 것이면 비어 있다(둘을 구분하지 않는다, D-12). */
    Optional<Reservation> findByIdAndShopId(Long id, Long shopId);

    /** 차량들의 예약이 상태와 무관하게 하나라도 있는지 (ReservationReader.existsAnyReservation). */
    boolean existsByShopIdAndVehicleIdIn(Long shopId, Collection<Long> vehicleIds);

    /** 그 연락 기록과 연결된 예약이 있는가 (P2-E2 3단계, 연락 하나에 예약 하나) */
    boolean existsByShopIdAndContactLogId(Long shopId, Long contactLogId);

    /** 연락 기록들과 연결된 예약 (P2-E2 3단계, API 58 {@code contactReservations}) */
    java.util.List<Reservation> findByShopIdAndContactLogIdIn(Long shopId, Collection<Long> contactLogIds);

    /** 차량들의 {@code status} 예약 중 예약 일시가 {@code from} 이상인 수 (노쇼 횟수, 정비소 조건 필수). */
    long countByShopIdAndVehicleIdInAndStatusAndReservedAtGreaterThanEqual(
        Long shopId, Collection<Long> vehicleIds, ReservationStatus status, LocalDateTime from);


    /**
     * 차량들의 유효 예약 후보: 상태가 {@code status}이고 예약 일시가 {@code from} 이후. 이른 순서로 돌려준다.
     * 차량마다 가장 이른 것을 고르는 일은 service가 한다.
     */
    @Query("""
        select r from Reservation r
        where r.shopId = :shopId
          and r.vehicleId in :vehicleIds
          and r.status = :status
          and r.reservedAt >= :from
        order by r.reservedAt asc, r.id asc
        """)
    List<Reservation> findByVehiclesAndStatusFrom(@Param("shopId") Long shopId,
                                                  @Param("vehicleIds") Collection<Long> vehicleIds,
                                                  @Param("status") ReservationStatus status,
                                                  @Param("from") LocalDateTime from);

    /** 담당 정비사의 유효 예약 후보(API 50, K10): 상태가 {@code status}이고 예약 일시가 {@code from} 이후인 가장 이른 예약. */
    Optional<Reservation> findFirstByShopIdAndAssigneeStaffIdAndStatusAndReservedAtGreaterThanEqualOrderByReservedAtAscIdAsc(
        Long shopId, Long assigneeStaffId, ReservationStatus status, LocalDateTime from);

    /** 담당 정비사의 {@code status} 예약 중 가장 이른 것(날짜 무관, 진행중용 D-52). */
    Optional<Reservation> findFirstByShopIdAndAssigneeStaffIdAndStatusOrderByReservedAtAscIdAsc(
        Long shopId, Long assigneeStaffId, ReservationStatus status);

    /**
     * 차량들의 {@code status} 예약을 날짜와 무관하게 이른 순서로 돌려준다. 진행중({@code IN_PROGRESS})은 날짜와 상관없이
     * 유효 예약이라서 쓴다 (D-52, R23).
     */
    @Query("""
        select r from Reservation r
        where r.shopId = :shopId
          and r.vehicleId in :vehicleIds
          and r.status = :status
        order by r.reservedAt asc, r.id asc
        """)
    List<Reservation> findByVehiclesAndStatus(@Param("shopId") Long shopId,
                                              @Param("vehicleIds") Collection<Long> vehicleIds,
                                              @Param("status") ReservationStatus status);

    /**
     * 기간 조회(API 15): 예약 일시가 {@code from} 이상 {@code toExclusive} 미만. 취소·노쇼도 포함하고 시각 순
     * (같은 시각은 id 순)으로 돌려준다. 쪽 나누기는 없다(최대 42일, 08 15번).
     */
    @Query("""
        select r from Reservation r
        where r.shopId = :shopId
          and r.reservedAt >= :from
          and r.reservedAt < :toExclusive
        order by r.reservedAt asc, r.id asc
        """)
    List<Reservation> findInPeriod(@Param("shopId") Long shopId,
                                   @Param("from") LocalDateTime from,
                                   @Param("toExclusive") LocalDateTime toExclusive);

    /** 운영 집계(04): 그 차량들의 예약 전부(상태·날짜 무관). */
    @Query("""
        select r from Reservation r
        where r.shopId = :shopId and r.vehicleId in :vehicleIds
        """)
    List<Reservation> findAllByVehicles(@Param("shopId") Long shopId, @Param("vehicleIds") Collection<Long> vehicleIds);

    /** 운영 브리핑(57): {@code RESERVED}이고 예약 일시가 {@code now} 이전(「처리 필요」, D-23). 이른 순. */
    @Query("""
        select r from Reservation r
        where r.shopId = :shopId
          and r.status = com.wanted.chagok.domain.reservation.entity.ReservationStatus.RESERVED
          and r.reservedAt < :now
        order by r.reservedAt asc, r.id asc
        """)
    List<Reservation> findNeedsAction(@Param("shopId") Long shopId, @Param("now") LocalDateTime now);

    /**
     * 기간 조회(API 15)의 "내 담당만" 보기: {@link #findInPeriod}와 같고 담당 정비사가 {@code assigneeId}인 예약만.
     * 화면 필터일 뿐이라 정비소 조건({@code shopId})은 그대로 둔다 — 다른 정비소 담당 id를 줘도 결과는 비어 있다 (08 15번).
     */
    @Query("""
        select r from Reservation r
        where r.shopId = :shopId
          and r.assigneeStaffId = :assigneeId
          and r.reservedAt >= :from
          and r.reservedAt < :toExclusive
        order by r.reservedAt asc, r.id asc
        """)
    List<Reservation> findInPeriodByAssignee(@Param("shopId") Long shopId,
                                             @Param("assigneeId") Long assigneeId,
                                             @Param("from") LocalDateTime from,
                                             @Param("toExclusive") LocalDateTime toExclusive);

    /**
     * 담당 중복 확인의 후보(API 16·19, R15~R18·R34·R35, D-21 개정): 같은 담당이 {@code [from, toExclusive)}에 시작하는 예약 중 상태가
     * {@code statuses}인 것. 시간 겹침은 칸 수를 보고 service가 {@code ReservationSlots.overlaps}로 거른다 — 범위는 새 예약 시작에서
     * (상한 − 1)칸 앞부터 새 예약 끝까지라 겹칠 수 있는 예약은 모두 들어온다. 인덱스 (shop_id, assignee_staff_id, reserved_at)를 쓴다.
     * 여럿이 겹치면 시작이 가장 이른 예약 번호를 주려고 시작·id 순으로 읽는다(08 0.3).
     */
    @Query("""
        select r from Reservation r
        where r.shopId = :shopId
          and r.assigneeStaffId = :assigneeId
          and r.reservedAt >= :from
          and r.reservedAt < :toExclusive
          and r.status in :statuses
        order by r.reservedAt asc, r.id asc
        """)
    List<Reservation> findSlotCandidates(@Param("shopId") Long shopId,
                                         @Param("assigneeId") Long assigneeId,
                                         @Param("from") LocalDateTime from,
                                         @Param("toExclusive") LocalDateTime toExclusive,
                                         @Param("statuses") Collection<ReservationStatus> statuses);

    /**
     * 월 요약(API 42)용: 기간 안 예약의 예약 일시와 상태 이름만. 상태는 문자열로 읽는다 — {@code IN_PROGRESS}·{@code NO_SHOW}는
     * V2 CHECK는 허용하지만 enum 값은 #33·#36이 더하므로, 엔티티로 읽으면 그 행에서 매핑 오류가 난다. 날짜별 집계는 service가 한다
     * (기간 최대 42일). 취소도 읽는다 — 상태별 건수에 필요하다.
     */
    @Query("""
        select r.reservedAt as reservedAt, cast(r.status as string) as status
        from Reservation r
        where r.shopId = :shopId
          and r.reservedAt >= :from
          and r.reservedAt < :toExclusive
        """)
    List<ReservedStatusRow> findStatusRowsInPeriod(@Param("shopId") Long shopId,
                                                   @Param("from") LocalDateTime from,
                                                   @Param("toExclusive") LocalDateTime toExclusive);

    /** {@link #findStatusRowsInPeriod}의 한 행. */
    interface ReservedStatusRow {

        LocalDateTime getReservedAt();

        String getStatus();
    }
}
