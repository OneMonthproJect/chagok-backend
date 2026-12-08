package com.wanted.chagok.screen.lifecycle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.wanted.chagok.domain.contact.api.ContactReader;
import com.wanted.chagok.domain.customer.api.CustomerRef;
import com.wanted.chagok.domain.customer.api.CustomerStatus;
import com.wanted.chagok.domain.customer.api.CustomerWriter;
import com.wanted.chagok.domain.customer.api.VehicleRef;
import com.wanted.chagok.domain.maintenance.api.MaintenanceReader;
import com.wanted.chagok.domain.reservation.api.ReservationReader;
import com.wanted.chagok.domain.reservation.api.ReservationRef;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.screen.lifecycle.service.LifecycleService;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

/** 43~47의 판정 순서와 업무 조건 (08 8.5). 도메인 api는 가짜(DB 없음). 잠금·동시성은 LifecycleApiDbTest가 본다. */
class LifecycleServiceTest {

    private static final long SHOP = 3L;
    private static final long CUSTOMER = 40L;
    private static final long V1 = 11L;
    private static final long V2 = 12L;

    private final CustomerWriter writer = mock(CustomerWriter.class);
    private final ReservationReader reservations = mock(ReservationReader.class);
    private final MaintenanceReader maintenance = mock(MaintenanceReader.class);
    private final ContactReader contacts = mock(ContactReader.class);
    private final LifecycleService service = new LifecycleService(writer, reservations, maintenance, contacts);

    private static CustomerRef customer(CustomerStatus status) {
        return new CustomerRef(CUSTOMER, "김민수", "010-0000-0001", true,
            List.of(new VehicleRef(V1, CUSTOMER, "12가0001", "K3", null, null, true),
                new VehicleRef(V2, CUSTOMER, "12가0002", "K5", null, null, false)), 0, status);
    }

    private static BusinessException error(ErrorCode code) {
        return new BusinessException(code);
    }

    private static void assertCode(Runnable action, ErrorCode code) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BusinessException.class,
            e -> assertThat(e.code()).isEqualTo(code));
    }

    @Test
    @DisplayName("43 잠금·상태 확인 → 유효 예약 확인(비활성 차량 포함 전부) → 저장 순서, 응답은 {customerId, status}")
    void deactivateCustomer() {
        when(writer.lockCustomerForDeactivate(SHOP, CUSTOMER)).thenReturn(customer(CustomerStatus.ACTIVE));
        when(reservations.findActiveByVehicleIds(SHOP, List.of(V1, V2))).thenReturn(Map.of());
        when(writer.deactivateCustomer(SHOP, CUSTOMER)).thenReturn(CustomerStatus.INACTIVE);

        var response = service.deactivateCustomer(SHOP, CUSTOMER);

        assertThat(response.customerId()).isEqualTo(CUSTOMER);
        assertThat(response.status()).isEqualTo(CustomerStatus.INACTIVE);
        InOrder order = inOrder(writer, reservations);
        order.verify(writer).lockCustomerForDeactivate(SHOP, CUSTOMER);
        order.verify(reservations).findActiveByVehicleIds(SHOP, List.of(V1, V2));
        order.verify(writer).deactivateCustomer(SHOP, CUSTOMER);
    }

    @Test
    @DisplayName("43 유효 예약이 있으면 409 HAS_ACTIVE_RESERVATION이고 저장하지 않는다")
    void deactivateBlockedByReservation() {
        when(writer.lockCustomerForDeactivate(SHOP, CUSTOMER)).thenReturn(customer(CustomerStatus.ACTIVE));
        when(reservations.findActiveByVehicleIds(SHOP, List.of(V1, V2)))
            .thenReturn(Map.of(V2, new ReservationRef(1L, V2, LocalDateTime.of(2026, 12, 5, 10, 0))));

        assertCode(() -> service.deactivateCustomer(SHOP, CUSTOMER), ErrorCode.HAS_ACTIVE_RESERVATION);
        verify(writer, never()).deactivateCustomer(anyLong(), anyLong());
    }

    @Test
    @DisplayName("43 상태 409·404는 잠금 단계에서 나가고 예약 조회도 하지 않는다 (상태 → 업무 조건 순서)")
    void deactivateStateErrorFirst() {
        when(writer.lockCustomerForDeactivate(SHOP, CUSTOMER)).thenThrow(error(ErrorCode.INVALID_STATUS_TRANSITION));

        assertCode(() -> service.deactivateCustomer(SHOP, CUSTOMER), ErrorCode.INVALID_STATUS_TRANSITION);
        verify(reservations, never()).findActiveByVehicleIds(anyLong(), any());
    }

    @Test
    @DisplayName("44 활성화는 예약을 보지 않고 {customerId, status}")
    void activateCustomer() {
        when(writer.activateCustomer(SHOP, CUSTOMER)).thenReturn(CustomerStatus.ACTIVE);

        assertThat(service.activateCustomer(SHOP, CUSTOMER).status()).isEqualTo(CustomerStatus.ACTIVE);
        verify(writer).lockCustomerForActivate(SHOP, CUSTOMER);
        verify(reservations, never()).findActiveByVehicleIds(anyLong(), any());
    }

    @Test
    @DisplayName("45 정비 기록·예약·연락 기록 중 하나라도 있으면 409 HAS_HISTORY, 아무것도 없을 때만 지운다")
    void deleteChecksEveryHistory() {
        when(writer.lockCustomerForDelete(SHOP, CUSTOMER)).thenReturn(customer(CustomerStatus.INACTIVE));

        when(maintenance.existsAnyRecord(SHOP, List.of(V1, V2))).thenReturn(true);
        assertCode(() -> service.deleteCustomer(SHOP, CUSTOMER), ErrorCode.HAS_HISTORY);

        when(maintenance.existsAnyRecord(SHOP, List.of(V1, V2))).thenReturn(false);
        when(reservations.existsAnyReservation(SHOP, List.of(V1, V2))).thenReturn(true);
        assertCode(() -> service.deleteCustomer(SHOP, CUSTOMER), ErrorCode.HAS_HISTORY);

        when(reservations.existsAnyReservation(SHOP, List.of(V1, V2))).thenReturn(false);
        when(contacts.existsAnyContact(SHOP, CUSTOMER)).thenReturn(true);
        assertCode(() -> service.deleteCustomer(SHOP, CUSTOMER), ErrorCode.HAS_HISTORY);
        verify(writer, never()).deleteCustomerWithVehicles(anyLong(), anyLong());

        when(contacts.existsAnyContact(SHOP, CUSTOMER)).thenReturn(false);
        service.deleteCustomer(SHOP, CUSTOMER);
        verify(writer).deleteCustomerWithVehicles(SHOP, CUSTOMER);
    }

    @Test
    @DisplayName("46 그 차량의 유효 예약만 본다, 있으면 409 HAS_ACTIVE_RESERVATION")
    void deactivateVehicle() {
        when(reservations.findActiveByVehicleIds(SHOP, List.of(V1)))
            .thenReturn(Map.of(V1, new ReservationRef(1L, V1, LocalDateTime.of(2026, 12, 5, 10, 0))));
        assertCode(() -> service.deactivateVehicle(SHOP, V1), ErrorCode.HAS_ACTIVE_RESERVATION);
        verify(writer, never()).deactivateVehicle(anyLong(), anyLong());

        when(reservations.findActiveByVehicleIds(SHOP, List.of(V1))).thenReturn(Map.of());
        when(writer.deactivateVehicle(SHOP, V1)).thenReturn(false);
        var response = service.deactivateVehicle(SHOP, V1);
        assertThat(response.vehicleId()).isEqualTo(V1);
        assertThat(response.active()).isFalse();
    }

    @Test
    @DisplayName("47 활성화: 잠금·상태 확인 뒤 저장, 응답은 {vehicleId, active}")
    void activateVehicle() {
        when(writer.activateVehicle(SHOP, V2)).thenReturn(true);

        assertThat(service.activateVehicle(SHOP, V2).active()).isTrue();
        verify(writer).lockVehicleForActivate(SHOP, V2);
    }
}
