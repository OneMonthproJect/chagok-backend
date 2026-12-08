package com.wanted.chagok.domain.reservation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.wanted.chagok.domain.account.api.AssigneeRef;
import com.wanted.chagok.domain.account.api.StaffReader;
import com.wanted.chagok.domain.customer.api.CustomerReader;
import com.wanted.chagok.domain.customer.api.CustomerWriter;
import com.wanted.chagok.domain.item.api.ItemReader;
import com.wanted.chagok.domain.reservation.dto.ReservationCreateRequest;
import com.wanted.chagok.domain.reservation.dto.ReservationUpdateRequest;
import com.wanted.chagok.domain.reservation.entity.Reservation;
import com.wanted.chagok.domain.reservation.entity.ReservationStatus;
import com.wanted.chagok.domain.reservation.repository.ReservationItemRepository;
import com.wanted.chagok.domain.reservation.repository.ReservationRepository;
import com.wanted.chagok.domain.reservation.repository.ReservationRevisionRepository;
import com.wanted.chagok.domain.reservation.service.ReservationService;
import com.wanted.chagok.domain.reservation.api.BusinessHoursForBooking;
import com.wanted.chagok.global.auth.StaffRole;
import com.wanted.chagok.global.config.ClockConfig;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * P2-E1 16·19 운영시간 검사(chagok-docs#335 계약 2장, 기본값 2) — shop·customer·account 계약과 Repository는 가짜(DB 없음).
 * 판정 자체(영업시간 밖·정기 휴무·임시 휴무·휴게)는 {@code BusinessCalendarTest}가 보고, 여기서는 400 모양·순서·잠금 순서·19의 검사 조건을 본다.
 * 실제 공유 잠금(FOR SHARE)·1차 캐시를 거치지 않는 재확인은 DB가 있어야 해 {@code BusinessHoursLockDbTest}가 본다.
 */
@ExtendWith(MockitoExtension.class)
class ReservationBusinessHoursServiceTest {

    private static final long SHOP = 3L;
    private static final long STAFF = 7L;
    private static final long VEHICLE = 4L;
    private static final long RES_ID = 5L;
    private static final LocalDateTime AT = LocalDateTime.of(2026, 11, 27, 19, 0);

    // 2026-11-24 15:00 (Asia/Seoul)
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-24T06:00:00Z"), ClockConfig.SEOUL);

    @Mock
    private ReservationRepository repository;
    @Mock
    private ReservationItemRepository itemRepository;
    @Mock
    private ReservationRevisionRepository revisionRepository;
    @Mock
    private CustomerReader customerReader;
    @Mock
    private CustomerWriter customerWriter;
    @Mock
    private ItemReader itemReader;
    @Mock
    private StaffReader staffReader;
    @Mock
    private BusinessHoursForBooking hours;

    private ReservationService service() {
        lenient().when(staffReader.findAssignees(SHOP)).thenReturn(List.of(new AssigneeRef(STAFF, "박사장", StaffRole.OWNER, 0)));
        lenient().when(staffReader.findAssigneesIncludingInactive(SHOP))
            .thenReturn(List.of(new AssigneeRef(STAFF, "박사장", StaffRole.OWNER, 0)));
        return new ReservationService(repository, itemRepository, revisionRepository, customerReader, customerWriter, itemReader,
            staffReader, hours, null, clock);
    }

    private static ReservationCreateRequest create(LocalDateTime at) {
        return new ReservationCreateRequest(VEHICLE, at, null, STAFF);
    }

    private Reservation existing() {
        Reservation r = Reservation.register(SHOP, VEHICLE, LocalDateTime.of(2026, 11, 26, 10, 0), false, "기존 메모", STAFF);
        ReflectionTestUtils.setField(r, "id", RES_ID);
        ReflectionTestUtils.setField(r, "status", ReservationStatus.RESERVED);
        ReflectionTestUtils.setField(r, "version", 0);
        when(repository.findByIdAndShopId(RES_ID, SHOP)).thenReturn(Optional.of(r));
        return r;
    }

    private static ReservationUpdateRequest update(LocalDateTime at, String memo) {
        return new ReservationUpdateRequest(0, at, memo == null ? null : new ReservationCreateRequest.Purpose(null, null, memo), null, null);
    }

    private static void assertOutside(Runnable action, String reason) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BusinessException.class, e -> {
            assertThat(e.code()).isEqualTo(ErrorCode.OUTSIDE_BUSINESS_HOURS);
            assertThat(e.code().status().value()).isEqualTo(400);
            assertThat(e.details()).isEqualTo(Map.of("reason", reason));
        });
    }

    @Test
    @DisplayName("16: 운영시간에 걸리면 400 OUTSIDE_BUSINESS_HOURS + details.reason, 담당 잠금·409 검사·저장 없음")
    void createOutsideHours() {
        when(hours.findConflict(SHOP, AT)).thenReturn(Optional.of("OUTSIDE_HOURS"));

        assertOutside(() -> service().create(SHOP, STAFF, create(AT)), "OUTSIDE_HOURS");

        verify(staffReader, never()).lockForAssignment(anyLong(), anyLong());
        verify(repository, never()).findByVehiclesAndStatusFrom(anyLong(), anyCollection(), any(), any());
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("16 소요 칸(D-21 개정, R36): 칸마다 보고 가장 이른 걸린 칸의 이유 — 19:00 3칸에서 20:00 칸만 걸리면 400, 저장 없음")
    void createOutsideHoursAtLaterSlot() {
        lenient().when(hours.findConflict(anyLong(), any())).thenReturn(Optional.empty());
        when(hours.findConflict(SHOP, AT.plusMinutes(60))).thenReturn(Optional.of("OUTSIDE_HOURS"));

        assertOutside(() -> service().create(SHOP, STAFF, new ReservationCreateRequest(VEHICLE, AT, null, STAFF, null, 3)), "OUTSIDE_HOURS");

        verify(hours).findConflict(SHOP, AT);
        verify(hours).findConflict(SHOP, AT.plusMinutes(30));
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("16: 잠금 순서는 차량 → 정비소(공유) → 검사 → 직원 (70·71과 교착 없이 줄 서기)")
    void createLockOrder() {
        when(repository.save(any(Reservation.class))).thenAnswer(inv -> {
            Reservation r = inv.getArgument(0);
            ReflectionTestUtils.setField(r, "id", 10L);
            ReflectionTestUtils.setField(r, "version", 0);
            return r;
        });

        service().create(SHOP, STAFF, create(AT));

        InOrder order = inOrder(customerWriter, hours, staffReader, repository);
        order.verify(customerWriter).getOwnedVehicleForVisit(SHOP, VEHICLE);
        order.verify(hours).lockForBooking(SHOP);
        order.verify(hours).findConflict(SHOP, AT);
        order.verify(staffReader).lockForAssignment(SHOP, STAFF);
        order.verify(repository).save(any(Reservation.class));
    }

    @Test
    @DisplayName("16: 형식 검사(30분 단위)·지난 날짜 400이 운영시간 검사보다 먼저다")
    void createFormatFirst() {
        assertThatThrownBy(() -> service().create(SHOP, STAFF, create(LocalDateTime.of(2026, 11, 27, 19, 10))))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_INPUT));
        assertThatThrownBy(() -> service().create(SHOP, STAFF, create(LocalDateTime.of(2026, 11, 20, 19, 0))))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.RESERVATION_PAST_DATE));
        verify(hours, never()).findConflict(anyLong(), any());
        verify(hours, never()).lockForBooking(anyLong());
    }

    @Test
    @DisplayName("19: 일시를 바꿔 걸리면 400 + reason, 차량·직원 잠금 전(형식 검사 뒤)이고 아무것도 바뀌지 않는다")
    void updateOutsideHours() {
        Reservation r = existing();
        when(hours.findConflict(SHOP, AT)).thenReturn(Optional.of("BREAK"));

        assertOutside(() -> service().update(ReservationTestStaff.owner(SHOP), RES_ID, update(AT, null)), "BREAK");

        verify(customerWriter, never()).getOwnedVehicleForVisit(anyLong(), anyLong());
        verify(staffReader, never()).lockForAssignment(anyLong(), anyLong());
        assertThat(r.getReservedAt()).isEqualTo(LocalDateTime.of(2026, 11, 26, 10, 0));
        assertThat(r.getVersion()).isZero();
    }

    @Test
    @DisplayName("19: 통과하면 차량 잠금 뒤 정비소를 공유 잠금하고 한 번 더 본다(등록과 같은 차량 → 정비소 → 직원 순서)")
    void updateRecheckAfterLock() {
        existing();
        when(repository.findByVehiclesAndStatusFrom(anyLong(), anyCollection(), any(), any())).thenReturn(List.of());

        service().update(ReservationTestStaff.owner(SHOP), RES_ID, update(AT, null));

        InOrder order = inOrder(customerWriter, hours, staffReader);
        order.verify(hours).findConflict(SHOP, AT);
        order.verify(customerWriter).getOwnedVehicleForVisit(SHOP, VEHICLE);
        order.verify(hours).lockForBooking(SHOP);
        order.verify(hours).findConflict(SHOP, AT);
        order.verify(staffReader).lockForAssignment(SHOP, STAFF);
    }

    @Test
    @DisplayName("19: 잠근 뒤 다시 보았을 때 걸리면(그사이 70·71 커밋) 400, 직원 잠금·변경 없음")
    void updateConflictAfterLock() {
        Reservation r = existing();
        when(hours.findConflict(SHOP, AT))
            .thenReturn(Optional.empty())
            .thenReturn(Optional.of("CLOSURE"));

        assertOutside(() -> service().update(ReservationTestStaff.owner(SHOP), RES_ID, update(AT, null)), "CLOSURE");

        verify(staffReader, never()).lockForAssignment(anyLong(), anyLong());
        assertThat(r.getReservedAt()).isEqualTo(LocalDateTime.of(2026, 11, 26, 10, 0));
    }

    @Test
    @DisplayName("19: 메모만 바꾸거나 지금과 같은 일시를 보내면 운영시간을 보지 않는다 — 걸린 예약도 고칠 수 있게(계약 기본값 2)")
    void updateWithoutTimeChange() {
        Reservation r = existing();
        lenient().when(repository.findByVehiclesAndStatusFrom(anyLong(), anyCollection(), any(), any())).thenReturn(List.of());
        lenient().when(hours.findConflict(anyLong(), any())).thenReturn(Optional.of("CLOSED_DAY"));

        service().update(ReservationTestStaff.owner(SHOP), RES_ID, update(null, "메모만"));
        assertThat(r.getPurposeMemo()).isEqualTo("메모만");
        // 메모만 바꾸면 직원 행을 잠그지 않으므로 정비소도 잠그지 않는다
        verify(hours, never()).lockForBooking(anyLong());
        clearInvocations(hours);

        service().update(ReservationTestStaff.owner(SHOP), RES_ID,
            new ReservationUpdateRequest(r.getVersion(), LocalDateTime.of(2026, 11, 26, 10, 0),
                new ReservationCreateRequest.Purpose(null, null, "같은 일시"), null, null));
        assertThat(r.getPurposeMemo()).isEqualTo("같은 일시");

        verify(hours, never()).findConflict(anyLong(), any());
        // 운영시간은 보지 않지만, 같은 일시를 보내면 직원 행을 잠그므로 그 전에 정비소 공유 잠금은 한다(등록과 같은 순서, chagok-backend#312 DL-1)
        verify(hours, times(1)).lockForBooking(SHOP);
    }

    @Test
    @DisplayName("19 담당만 바꿈(DL-1): 운영시간은 보지 않지만 직원 행 잠금 전에 정비소 공유 잠금 — 차량 → 정비소 → 직원 순서(16과 같음)")
    void reassignOnlyLocksShopBeforeStaff() {
        Reservation r = existing();
        long other = STAFF + 1;
        lenient().when(staffReader.findAssignees(SHOP)).thenReturn(List.of(
            new AssigneeRef(STAFF, "박사장", StaffRole.OWNER, 0), new AssigneeRef(other, "김정비", StaffRole.MECHANIC, 1)));
        lenient().when(staffReader.findAssigneesIncludingInactive(SHOP)).thenReturn(List.of(
            new AssigneeRef(STAFF, "박사장", StaffRole.OWNER, 0), new AssigneeRef(other, "김정비", StaffRole.MECHANIC, 1)));
        lenient().when(repository.findByVehiclesAndStatusFrom(anyLong(), anyCollection(), any(), any())).thenReturn(List.of());

        new ReservationService(repository, itemRepository, revisionRepository, customerReader, customerWriter, itemReader,
            staffReader, hours, null, clock)
            .update(ReservationTestStaff.owner(SHOP), RES_ID, new ReservationUpdateRequest(0, null, null, other, "교대"));

        assertThat(r.getAssigneeStaffId()).isEqualTo(other);
        verify(hours, never()).findConflict(anyLong(), any());
        InOrder order = inOrder(customerWriter, hours, staffReader);
        order.verify(customerWriter).getOwnedVehicleForVisit(SHOP, VEHICLE);
        order.verify(hours).lockForBooking(SHOP);
        // 요청자(ReservationTestStaff.owner = 직원 0)와 새 담당을 id 순으로
        order.verify(staffReader).lockForAssignment(SHOP, 0L);
        order.verify(staffReader).lockForAssignment(SHOP, other);
    }

    // 기존 예약 11-26 10:00 1칸 — 칸 수만 바꾸는 19(D-21 개정)
    private static final LocalDateTime EXISTING_AT = LocalDateTime.of(2026, 11, 26, 10, 0);

    private static ReservationUpdateRequest slotsOnly(int slotCount) {
        return new ReservationUpdateRequest(0, null, null, null, null, slotCount);
    }

    @Test
    @DisplayName("19 칸 수만(D-21 개정, R36): 늘린 뒤 칸이 운영시간에 걸리면 400 + reason, 차량·직원 잠금 전이고 칸 수·version 그대로")
    void updateSlotsOnlyLaterSlotOutside() {
        Reservation r = existing();
        lenient().when(hours.findConflict(anyLong(), any())).thenReturn(Optional.empty());
        when(hours.findConflict(SHOP, EXISTING_AT.plusMinutes(60))).thenReturn(Optional.of("OUTSIDE_HOURS"));

        assertOutside(() -> service().update(ReservationTestStaff.owner(SHOP), RES_ID, slotsOnly(3)), "OUTSIDE_HOURS");

        verify(customerWriter, never()).getOwnedVehicleForVisit(anyLong(), anyLong());
        verify(staffReader, never()).lockForAssignment(anyLong(), anyLong());
        assertThat(r.getSlotCount()).isEqualTo(1);
        assertThat(r.getVersion()).isZero();
    }

    @Test
    @DisplayName("19 칸 수만(D-21 개정): 칸마다 판정 → 차량 잠금 → 정비소 공유 잠금 → 칸마다 재확인 → 직원 잠금 순서, 날짜·같은 차량 검사 없음")
    void updateSlotsOnlyLockOrder() {
        Reservation r = existing();

        service().update(ReservationTestStaff.owner(SHOP), RES_ID, slotsOnly(2));

        InOrder order = inOrder(customerWriter, hours, staffReader);
        order.verify(hours).findConflict(SHOP, EXISTING_AT);
        order.verify(hours).findConflict(SHOP, EXISTING_AT.plusMinutes(30));
        order.verify(customerWriter).getOwnedVehicleForVisit(SHOP, VEHICLE);
        order.verify(hours).lockForBooking(SHOP);
        order.verify(hours).findConflict(SHOP, EXISTING_AT);
        order.verify(hours).findConflict(SHOP, EXISTING_AT.plusMinutes(30));
        order.verify(staffReader).lockForAssignment(SHOP, STAFF);
        verify(repository, never()).findByVehiclesAndStatusFrom(anyLong(), anyCollection(), any(), any());
        assertThat(r.getSlotCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("19 칸 수만(D-21 개정): 담당이 비활성이어도 막지 않는다 — 활성 확인은 재배정할 때만(08 8.1 50)")
    void updateSlotsOnlyInactiveAssignee() {
        Reservation r = existing();
        ReservationService service = service();
        lenient().when(staffReader.findAssignees(SHOP)).thenReturn(List.of());

        service.update(ReservationTestStaff.owner(SHOP), RES_ID, slotsOnly(2));

        verify(staffReader, never()).requireActiveAssignee(anyLong(), anyLong());
        verify(staffReader).lockForAssignment(SHOP, STAFF);
        assertThat(r.getSlotCount()).isEqualTo(2);
    }
}
