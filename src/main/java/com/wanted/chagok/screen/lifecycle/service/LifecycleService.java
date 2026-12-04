package com.wanted.chagok.screen.lifecycle.service;

import com.wanted.chagok.domain.contact.api.ContactReader;
import com.wanted.chagok.domain.customer.api.CustomerRef;
import com.wanted.chagok.domain.customer.api.CustomerStatus;
import com.wanted.chagok.domain.customer.api.CustomerWriter;
import com.wanted.chagok.domain.customer.api.VehicleRef;
import com.wanted.chagok.domain.maintenance.api.MaintenanceReader;
import com.wanted.chagok.domain.reservation.api.ReservationReader;
import com.wanted.chagok.global.audit.AuditLog;
import com.wanted.chagok.global.audit.AuditLog.Event;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.screen.lifecycle.dto.CustomerStatusResponse;
import com.wanted.chagok.screen.lifecycle.dto.VehicleActiveResponse;
import java.util.Collection;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * API 43~47 고객·차량 비활성화·활성화·삭제 조립 (08 8.5, 04 F-CUS-10). 판정은 여러 도메인(고객·예약·정비·연락)에 걸치므로
 * 여기서 각 {@code api}를 불러 한 트랜잭션으로 묶는다(D-74, CONVENTIONS 5장). 업무 규칙의 원본은 각 도메인이다:
 * 상태 전이는 customer Entity, 유효 예약은 reservation, 이력은 각 도메인의 {@code existsAny…}.
 *
 * <p>순서는 08 8.5와 같다: 형식(400, Controller) → 정비소 소유(404) → 지금 상태(409 {@code INVALID_STATUS_TRANSITION}) →
 * 업무 조건(409 {@code HAS_ACTIVE_RESERVATION}·{@code HAS_HISTORY}) → 저장. 앞의 둘은 {@code CustomerWriter.lock…For…}가 한 번에 한다.
 *
 * <p><b>잠금</b>: 판정 전에 차량(id 오름차순) → 고객 순으로 행을 잠근다(예약 등록 16·변경 19·방문 접수 39·정비 기록 12가
 * {@code getOwnedVehicleForVisit}로 같은 순서로 잠근다). 그래서 판정과 저장 사이에 예약·기록이 새로 생기지 않는다.
 * {@code lock…For…}는 이 트랜잭션의 <b>첫 고객 읽기</b>여야 한다(MySQL 기본 격리 REPEATABLE READ에서 잠금 전에 일반 읽기를 하면
 * 그 시점 스냅샷에 고정돼 잠근 뒤에 커밋된 예약이 안 보인다). 그 뒤의 일반 읽기(예약·이력 조회)는 잠근 뒤의 스냅샷이다.
 */
@Service
public class LifecycleService {

    private final CustomerWriter customerWriter;
    private final ReservationReader reservationReader;
    private final MaintenanceReader maintenanceReader;
    private final ContactReader contactReader;

    public LifecycleService(CustomerWriter customerWriter, ReservationReader reservationReader,
                            MaintenanceReader maintenanceReader, ContactReader contactReader) {
        this.customerWriter = customerWriter;
        this.reservationReader = reservationReader;
        this.maintenanceReader = maintenanceReader;
        this.contactReader = contactReader;
    }

    /** API 43. 그 고객 차량(비활성 포함) 중 하나라도 유효 예약이 있으면 409 {@code HAS_ACTIVE_RESERVATION}. */
    @Transactional
    public CustomerStatusResponse deactivateCustomer(long shopId, long customerId) {
        CustomerRef customer = customerWriter.lockCustomerForDeactivate(shopId, customerId);
        requireNoActiveReservation(shopId, vehicleIds(customer));
        CustomerStatus status = customerWriter.deactivateCustomer(shopId, customerId);
        return new CustomerStatusResponse(customerId, status);
    }

    /** API 44. 차량의 {@code active}는 바꾸지 않는다(고객 상태만). */
    @Transactional
    public CustomerStatusResponse activateCustomer(long shopId, long customerId) {
        customerWriter.lockCustomerForActivate(shopId, customerId);
        CustomerStatus status = customerWriter.activateCustomer(shopId, customerId);
        return new CustomerStatusResponse(customerId, status);
    }

    /** API 45. 정비 기록·예약(상태 무관)·연락 기록이 하나라도 있으면 409 {@code HAS_HISTORY}. 이력 없는 차량도 함께 지운다. */
    @Transactional
    public void deleteCustomer(long shopId, long customerId) {
        CustomerRef customer = customerWriter.lockCustomerForDelete(shopId, customerId);
        List<Long> vehicleIds = vehicleIds(customer);
        if (maintenanceReader.existsAnyRecord(shopId, vehicleIds)
            || reservationReader.existsAnyReservation(shopId, vehicleIds)
            || contactReader.existsAnyContact(shopId, customerId)) {
            throw new BusinessException(ErrorCode.HAS_HISTORY);
        }
        customerWriter.deleteCustomerWithVehicles(shopId, customerId);
        AuditLog.ok(Event.CUSTOMER_DELETED, AuditLog.customer(customerId));
    }

    /** API 46. 그 차량의 유효 예약이 있으면 409 {@code HAS_ACTIVE_RESERVATION}. */
    @Transactional
    public VehicleActiveResponse deactivateVehicle(long shopId, long vehicleId) {
        customerWriter.lockVehicleForDeactivate(shopId, vehicleId);
        requireNoActiveReservation(shopId, List.of(vehicleId));
        return new VehicleActiveResponse(vehicleId, customerWriter.deactivateVehicle(shopId, vehicleId));
    }

    /** API 47. 고객이 ACTIVE가 아니면 409(고객을 먼저 활성화해야 한다). */
    @Transactional
    public VehicleActiveResponse activateVehicle(long shopId, long vehicleId) {
        customerWriter.lockVehicleForActivate(shopId, vehicleId);
        return new VehicleActiveResponse(vehicleId, customerWriter.activateVehicle(shopId, vehicleId));
    }

    private static List<Long> vehicleIds(CustomerRef customer) {
        return customer.vehicles().stream().map(VehicleRef::vehicleId).toList();
    }

    private void requireNoActiveReservation(long shopId, Collection<Long> vehicleIds) {
        if (!reservationReader.findActiveByVehicleIds(shopId, vehicleIds).isEmpty()) {
            throw new BusinessException(ErrorCode.HAS_ACTIVE_RESERVATION);
        }
    }
}
