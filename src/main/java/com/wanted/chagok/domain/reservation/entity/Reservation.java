package com.wanted.chagok.domain.reservation.entity;

import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.LocalDateTime;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

/**
 * {@code reservation} 표 (07 3.8, V1). 칼럼은 V1과 같고 {@code ddl-auto: validate}로 확인한다.
 *
 * <p>다른 도메인(차량·담당 정비사)은 ID로만 가진다(CONVENTIONS 5장). 복합 FK는 Flyway에만 있다(07 6.2).
 * setter는 없고 상태 변경은 이름 있는 메서드로만 한다(CONVENTIONS 4장 — 끝난 예약을 바꾸려 하면 여기서 거절한다).
 * 동시 수정은 {@code @Version}이 막는다(D-42).
 */
@Entity
@Table(name = "reservation")
@EntityListeners(AuditingEntityListener.class)
public class Reservation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "shop_id", nullable = false, updatable = false)
    private Long shopId;

    @Column(name = "vehicle_id", nullable = false, updatable = false)
    private Long vehicleId;

    @Column(name = "reserved_at", nullable = false)
    private LocalDateTime reservedAt;

    // validate가 MySQL enum 타입을 기대해 실패하는 것을 막으려 VARCHAR로 고정한다 (07 6.2)
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 20)
    private ReservationStatus status;

    @Column(name = "purpose_other", nullable = false)
    private boolean purposeOther;

    @Column(name = "purpose_memo", length = 200)
    private String purposeMemo;

    @Column(name = "assignee_staff_id", nullable = false)
    private Long assigneeStaffId;

    @Column(name = "created_by_staff_id", nullable = false, updatable = false)
    private Long createdByStaffId;

    @Version
    @Column(name = "version", nullable = false)
    private Integer version;

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @LastModifiedDate
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    /**
     * 취소 처리 시각 (V5, ㉑ chagok-backend#224, 계약 chagok-docs#317 issuecomment-7371208653). 취소({@code CANCELED})일 때만 값이 있고
     * (DB CHECK), V5 전에 취소된 예약·시연 시드는 NULL(「취소 시각 기록 없음」)이다. 노쇼 → 취소 정정이면 정정한 시각이다.
     */
    @Column(name = "canceled_at")
    private LocalDateTime canceledAt;

    /** 취소 사유 (V8, P2-E2 3단계). 취소일 때만 값이 있을 수 있고(DB CHECK) 고르지 않으면 NULL(「미입력」). */
    @Enumerated(EnumType.STRING)
    @Column(name = "cancel_reason", length = 20)
    private CancelReason cancelReason;

    /** 이 예약을 만든 「예약함」 연락 기록 (V8, API 16 {@code contactLogId}, 같은 정비소 복합 FK). 연락 하나에 예약 하나. 바꾸지 않는다. */
    @Column(name = "contact_log_id", updatable = false)
    private Long contactLogId;

    /** 소요 칸 수 1~4 (V9, D-21 개정). 끝 시각 = {@code reservedAt} + 칸 수 × 30분. V9 전 행은 기본값 1 */
    @Column(name = "slot_count", nullable = false)
    private byte slotCount = 1;

    protected Reservation() {
    }

    private Reservation(long shopId, long vehicleId, LocalDateTime reservedAt, boolean purposeOther, String purposeMemo,
                        long assigneeStaffId, long createdByStaffId) {
        this.shopId = shopId;
        this.vehicleId = vehicleId;
        this.reservedAt = reservedAt;
        this.status = ReservationStatus.RESERVED;
        this.purposeOther = purposeOther;
        this.purposeMemo = purposeMemo;
        this.assigneeStaffId = assigneeStaffId;
        this.createdByStaffId = createdByStaffId;
    }

    /**
     * 새 예약. 상태는 {@code RESERVED}, {@code version}은 저장할 때 0에서 시작한다(08 16번).
     * 30분 단위·날짜·같은 차량 유효 예약 같은 입력 검증은 service가 먼저 한다.
     * 근거: 04 F-RSV-01, D-51 — P0-나머지부터 담당({@code assigneeStaffId})은 요청 값이고 등록자와 다를 수 있다.
     */
    public static Reservation register(long shopId, long vehicleId, LocalDateTime reservedAt, boolean purposeOther,
                                       String purposeMemo, long assigneeStaffId, long createdByStaffId) {
        return new Reservation(shopId, vehicleId, reservedAt, purposeOther, purposeMemo, assigneeStaffId, createdByStaffId);
    }

    /** 소요 칸 수를 정한 새 예약 (D-21 개정, 16 {@code slotCount}). 범위(1~4)·24:00 검증은 service가 먼저 한다. */
    public static Reservation register(long shopId, long vehicleId, LocalDateTime reservedAt, int slotCount, boolean purposeOther,
                                       String purposeMemo, long assigneeStaffId, long createdByStaffId) {
        Reservation r = new Reservation(shopId, vehicleId, reservedAt, purposeOther, purposeMemo, assigneeStaffId, createdByStaffId);
        r.slotCount = (byte) slotCount;
        return r;
    }

    /** 담당이 등록한 계정과 같은 예약(P0-핵심의 모양). 담당을 따로 고르지 않는 곳(테스트 자료 등)에서 쓴다. */
    public static Reservation register(long shopId, long vehicleId, LocalDateTime reservedAt, boolean purposeOther,
                                       String purposeMemo, long staffId) {
        return register(shopId, vehicleId, reservedAt, purposeOther, purposeMemo, staffId, staffId);
    }

    /**
     * 상태·일시를 바꿀 수 있는 예약인지 확인한다 (08 18·19번 공통 순서). 지금 상태가 {@code RESERVED}가 아니면
     * 409 {@code INVALID_STATUS_TRANSITION}, 요청 {@code version}이 DB 값과 다르면 409 {@code CONCURRENT_MODIFICATION}.
     * 상태 확인이 먼저라서 다른 직원이 이미 끝낸 예약에 낡은 {@code version}으로 보내면 상태 오류가 난다(R10).
     * 비교한 뒤 저장 사이의 충돌은 {@code @Version}이 잡는다.
     *
     * @param expectedVersion 화면이 읽은 예약의 {@code version}
     */
    public void assertChangeable(int expectedVersion) {
        if (status != ReservationStatus.RESERVED) {
            throw new BusinessException(ErrorCode.INVALID_STATUS_TRANSITION);
        }
        requireVersion(expectedVersion);
    }

    /** 요청 {@code version}이 DB 값과 같은지 서버가 직접 비교한다 (08 18~21번). 다르면 409 {@code CONCURRENT_MODIFICATION}. */
    private void requireVersion(int expectedVersion) {
        if (version == null || version != expectedVersion) {
            throw new BusinessException(ErrorCode.CONCURRENT_MODIFICATION);
        }
    }

    /**
     * 방문 완료·취소처럼 {@code RESERVED}뿐 아니라 {@code IN_PROGRESS}에서도 되는 전이의 확인 (08 18번, D-52).
     * 순서는 {@link #assertChangeable}와 같다: 상태(409 {@code INVALID_STATUS_TRANSITION}) → {@code version}(409
     * {@code CONCURRENT_MODIFICATION}).
     */
    public void assertCompletable(int expectedVersion) {
        if (status != ReservationStatus.RESERVED && status != ReservationStatus.IN_PROGRESS) {
            throw new BusinessException(ErrorCode.INVALID_STATUS_TRANSITION);
        }
        requireVersion(expectedVersion);
    }

    /** 방문 완료 (08 18번, 04 F-RSV-04). 시각 전·후 모두, 예약 또는 진행중에서 가능하다. 확인 순서는 {@link #assertCompletable}. */
    public void complete(int expectedVersion) {
        assertCompletable(expectedVersion);
        this.status = ReservationStatus.COMPLETED;
    }

    /**
     * 방문 접수 (08 39번, 04 F-RSV-09, D-52): 차량이 도착해 예약이 진행중이 된다. {@code RESERVED}에서만, 시각 전·후 모두 가능하다
     * (D-23). 확인 순서는 {@link #assertChangeable}. 진행중 예약의 변경(19)은 같은 확인에서 409로 막힌다.
     */
    public void start(int expectedVersion) {
        assertChangeable(expectedVersion);
        this.status = ReservationStatus.IN_PROGRESS;
    }

    /**
     * 취소 (08 20번, 04 F-RSV-07). {@code RESERVED}·{@code IN_PROGRESS}에서 시각 전·후 모두 가능하고, 끝난 예약(완료·취소·노쇼)은
     * 409 {@code INVALID_STATUS_TRANSITION}. 순서는 18과 같다: 상태 → {@code version}(409 {@code CONCURRENT_MODIFICATION}).
     * 취소 시각({@code canceledAt})을 남긴다(㉑). 취소 사유는 선택값이다(P2-E2 3단계, POL-100 개정 — 없으면 「미입력」).
     *
     * @param now    호출하는 쪽이 {@code Clock}에서 꺼내 넘긴다(Entity는 시각을 직접 읽지 않는다)
     * @param reason 고른 사유. 없으면 null
     */
    public void cancel(int expectedVersion, LocalDateTime now, CancelReason reason) {
        assertCompletable(expectedVersion);
        this.status = ReservationStatus.CANCELED;
        this.canceledAt = now;
        this.cancelReason = reason;
    }

    /** 사유 없이 취소(시험·기존 호출) */
    public void cancel(int expectedVersion, LocalDateTime now) {
        cancel(expectedVersion, now, null);
    }

    /** 「예약함」 연락 기록에서 등록한 예약이면 그 연락을 가리킨다(API 16, 등록 직후 한 번만). */
    public void linkContact(long contactLogId) {
        if (this.contactLogId == null) {
            this.contactLogId = contactLogId;
        }
    }

    /**
     * 노쇼 (08 21번, 04 F-RSV-08, R6). {@code RESERVED}이고 예약 시각이 현재보다 이전인 예약만 가능하다. 순서: 상태 →
     * {@code version} → 시각(아니면 409 {@code INVALID_STATUS_TRANSITION}). 시각 판정은 "처리 필요"({@link #needsAction})와 같은
     * 기준(예약 시각이 현재보다 이전)이다.
     *
     * @param now 호출하는 쪽이 {@code Clock}에서 꺼내 넘긴다(Entity는 시각을 직접 읽지 않는다)
     */
    public void markNoShow(int expectedVersion, LocalDateTime now) {
        if (status != ReservationStatus.RESERVED) {
            throw new BusinessException(ErrorCode.INVALID_STATUS_TRANSITION);
        }
        requireVersion(expectedVersion);
        if (!reservedAt.isBefore(now)) {
            throw new BusinessException(ErrorCode.INVALID_STATUS_TRANSITION);
        }
        this.status = ReservationStatus.NO_SHOW;
    }

    /**
     * 예약 변경 (08 19번, D-42): 값이 있는 것만 바꾼다. 고객·차량은 바꿀 수 없어 인자에 없다. 입력 검증(30분 단위·날짜·항목)과
     * {@link #assertChangeable}는 호출하는 쪽이 먼저 했다는 전제다(상태 규칙은 그 한 곳에만 둔다).
     *
     * @param now          호출하는 쪽이 {@code Clock}에서 꺼내 넘긴다(Entity는 시각을 직접 읽지 않는다). 수정 시각에 쓴다
     * @param reservedAt   null이면 그대로
     * @param purposeOther null이면 그대로
     * @param purposeMemo  null이면 그대로(비우려면 빈 문자열)
     */
    public void change(LocalDateTime now, LocalDateTime reservedAt, Boolean purposeOther, String purposeMemo) {
        change(now, reservedAt, null, purposeOther, purposeMemo);
    }

    /**
     * {@link #change(LocalDateTime, LocalDateTime, Boolean, String)}에 소요 칸 수(D-21 개정, 19 {@code slotCount})를 더한 것.
     *
     * @param slotCount null이면 그대로. 범위·24:00·겹침·운영시간 검증은 service가 먼저 한다
     */
    public void change(LocalDateTime now, LocalDateTime reservedAt, Integer slotCount, Boolean purposeOther, String purposeMemo) {
        if (slotCount != null) {
            this.slotCount = slotCount.byteValue();
        }
        // 예약 목적 항목만 바뀌면 이 행의 칼럼은 그대로라 @Version이 오르지 않는다(R11). 그래서 수정 시각을 항상 앞으로 밀어
        // 행을 확실히 "바뀐 것"으로 만든다 — 08 19번이 허용한 updated_at 갱신 방식. 같은 초에 겹쳐도 한 칸 앞으로 둔다.
        this.updatedAt = updatedAt != null && !now.isAfter(updatedAt) ? updatedAt.plusSeconds(1) : now;
        if (reservedAt != null) {
            this.reservedAt = reservedAt;
        }
        if (purposeOther != null) {
            this.purposeOther = purposeOther;
        }
        if (purposeMemo != null) {
            this.purposeMemo = purposeMemo.isEmpty() ? null : purposeMemo;
        }
    }

    /**
     * 정정할 수 있는 예약인지 확인한다 (08 40번). 끝난 예약({@code COMPLETED}·{@code CANCELED}·{@code NO_SHOW})이 아니면
     * 409 {@code INVALID_STATUS_TRANSITION}("처리 필요"인 예약의 정리는 정정이 아니라 18·20·21), 요청 {@code version}이 DB 값과 다르면
     * 409 {@code CONCURRENT_MODIFICATION}. 순서는 {@link #assertChangeable}와 같다(상태가 먼저).
     */
    public void assertCorrectable(int expectedVersion) {
        if (status != ReservationStatus.COMPLETED && status != ReservationStatus.CANCELED && status != ReservationStatus.NO_SHOW) {
            throw new BusinessException(ErrorCode.INVALID_STATUS_TRANSITION);
        }
        requireVersion(expectedVersion);
    }

    /**
     * 상태 정정 (08 40번 허용표, D-53): 취소→노쇼, 노쇼→취소, 취소→완료, 노쇼→완료. 완료에서는 어디로도 못 바꾸고(완료→취소·노쇼 R26),
     * 허용표 밖은 모두 409 {@code INVALID_STATUS_TRANSITION}이다. 사장 전용·같은 값 제외는 service가 먼저 판정한 전제다.
     * 취소 시각(㉑): 취소로 정정하면 정정한 시각을 남기고, 취소에서 다른 상태로 정정하면 비운다(DB CHECK — 취소에만 값).
     *
     * @param now 호출하는 쪽이 {@code Clock}에서 꺼내 넘긴다
     */
    public void correctStatus(ReservationStatus target, LocalDateTime now) {
        boolean fromCancelOrNoShow = status == ReservationStatus.CANCELED || status == ReservationStatus.NO_SHOW;
        boolean allowed = fromCancelOrNoShow && target != status && isCorrectTarget(target);
        if (!allowed) {
            throw new BusinessException(ErrorCode.INVALID_STATUS_TRANSITION);
        }
        this.status = target;
        this.canceledAt = target == ReservationStatus.CANCELED ? now : null;
        // 정정으로 취소가 되면 사유는 「미입력」, 취소에서 벗어나면 비운다(DB CHECK: 취소일 때만)
        this.cancelReason = null;
    }

    /** 정정(API 40)의 대상이 될 수 있는 상태 (08 40번): 완료·취소·노쇼. 예약·진행중으로 정정하는 것은 허용표에 없다. service의 형식 검사와 {@link #correctStatus}가 같이 쓴다. */
    public static boolean isCorrectTarget(ReservationStatus target) {
        return target == ReservationStatus.CANCELED || target == ReservationStatus.NO_SHOW || target == ReservationStatus.COMPLETED;
    }

    /** 예약 메모 정정 (08 40번): 빈 문자열이면 비운다(19와 같음). 권한·기간·같은 값 제외는 service가 먼저 판정한 전제다. */
    public void correctMemo(String memo) {
        this.purposeMemo = memo == null || memo.isEmpty() ? null : memo;
    }

    /**
     * 담당 재배정 (08 19번, D-53). 새 담당이 그 정비소 사장·정비사인지, 마감·사유가 맞는지는 service가 먼저 확인한 값이다.
     * 수정 시각은 {@link #change}가 갱신하므로 같은 요청에서 {@code change}를 함께 불러 {@code version}이 오르게 한다.
     */
    public void reassignTo(long assigneeStaffId) {
        this.assigneeStaffId = assigneeStaffId;
    }

    /**
     * "처리 필요" 표시 (08 15번 {@code needsAction}, D-23): 상태가 {@code RESERVED}인데 예약 시각이 현재보다 이전.
     * 시각이 지나도 상태는 바뀌지 않고 화면이 이 값으로 표시한다. 판정은 여기 한 곳이다(CONVENTIONS 4장).
     *
     * @param now 호출하는 쪽이 {@code Clock}에서 꺼내 넘긴다(Entity는 시각을 직접 읽지 않는다)
     */
    public boolean needsAction(LocalDateTime now) {
        return status == ReservationStatus.RESERVED && reservedAt.isBefore(now);
    }

    public Long getId() {
        return id;
    }

    public Long getShopId() {
        return shopId;
    }

    public Long getVehicleId() {
        return vehicleId;
    }

    /** 소요 칸 수 1~4 (V9, D-21 개정) */
    public int getSlotCount() {
        return slotCount;
    }

    public LocalDateTime getReservedAt() {
        return reservedAt;
    }

    public ReservationStatus getStatus() {
        return status;
    }

    public boolean isPurposeOther() {
        return purposeOther;
    }

    public String getPurposeMemo() {
        return purposeMemo;
    }

    public Long getAssigneeStaffId() {
        return assigneeStaffId;
    }

    /** 등록 시각 (운영 집계 04의 「연락 뒤 예약」 판정 재료) */
    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public Long getCreatedByStaffId() {
        return createdByStaffId;
    }

    public Integer getVersion() {
        return version;
    }

    /** 취소 처리 시각(㉑). 취소가 아니거나 V5 전 취소면 null */
    public CancelReason getCancelReason() {
        return cancelReason;
    }

    public Long getContactLogId() {
        return contactLogId;
    }

    public LocalDateTime getCanceledAt() {
        return canceledAt;
    }
}
