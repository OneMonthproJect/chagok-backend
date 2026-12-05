package com.wanted.chagok.domain.customer.api;

import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.global.response.ApiResponse.FieldErrorDetail;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * customer가 다른 도메인에 주는 쓰기 계약 (maintenance 방문·정비 기록 저장 API 12). 읽기 계약 {@link CustomerReader}와 나눠 둔다.
 * 구현은 {@code CustomerService}. 기존 메서드는 바꾸지 않고 메서드를 더한다 (CONVENTIONS 3장).
 */
public interface CustomerWriter {

    /**
     * 방문 저장 트랜잭션의 첫 차량 조회에서 행을 잠근다. 잠금은 트랜잭션 종료까지 유지된다.
     * 없거나 다른 정비소 차량이면 404 {@code NOT_FOUND}. 차량이 비활성이거나 그 고객이 {@code ACTIVE}가 아니면
     * 409 {@code INVALID_STATUS_TRANSITION}이다 (04 F-CUS-10: 새 예약·예약 변경·방문 접수·정비 기록은 활성 고객·차량에만).
     * 잠금 순서는 차량 → 고객이다 (고객·차량 비활성화·삭제와 서로 기다리다 멈추지 않게, lifecycle 메서드도 같은 순서).
     */
    VehicleRef getOwnedVehicleForVisit(long shopId, long vehicleId);

    /**
     * 정비 기록 수정(API 37)·지난 예약 정정(API 40) 준비 (04 F-CUS-10·K22, chagok-docs#305 PM 결정, chagok-backend#195).
     * 그 차량 → 고객을 잠그고, 고객이 익명화됐으면 409 {@code INVALID_STATUS_TRANSITION}이다(되돌릴 수 없는 익명화 뒤 기록·예약이 바뀌지 않게).
     * 비활성 고객·비활성 차량은 통과한다(기존 기록 수정·정정은 막지 않는다 — {@link #getOwnedVehicleForVisit}와 다른 점).
     * 없거나 다른 정비소 차량이면 404 {@code NOT_FOUND}. 잠금 순서는 차량 → 고객이고, 호출한 쪽의 쓰기 트랜잭션에 참여한다.
     */
    void lockVehicleForRecordEdit(long shopId, long vehicleId);

    /**
     * 방문·정비 기록을 저장할 때 차량에 연식과 최근 주행거리를 반영한다 (08 12, 04 F-MNT-01, D-58, 05 POL-60).
     * 호출하는 쪽의 트랜잭션에 참여하므로, 기록 저장이 실패하면 이 변경도 함께 취소된다.
     *
     * <ul>
     *   <li>없거나 다른 정비소 차량이면 404 {@code NOT_FOUND}.</li>
     *   <li>{@code modelYear}: 차량의 연식이 비어 있을 때만 채운다. 이미 있으면 바꾸지 않는다. 값이 있으면 범위(1980 ~ 현재 연도 + 1)를
     *       확인하고 벗어나면 400 {@code INVALID_INPUT}({@code fieldErrors}의 필드는 {@code vehicle.modelYear}).</li>
     *   <li>{@code mileage}: 차량의 최근 주행거리가 비어 있거나 이 값이 더 클 때만 갱신한다. 같거나 작으면 바꾸지 않고 오류도 아니다.
     *       0 미만이거나 2,000,000 초과이면 400 {@code INVALID_INPUT}({@code fieldErrors}의 필드는 {@code mileage}).</li>
     *   <li>둘 다 {@code null}이면 아무것도 바꾸지 않는다(차량 소속은 확인한다).</li>
     * </ul>
     */
    void applyVisit(long shopId, long vehicleId, Integer modelYear, Integer mileage);

    /**
     * {@link #applyVisit(long, long, Integer, Integer)}와 같되, 연식 범위 오류({@code fieldErrors})의 필드 이름을 호출하는 API의
     * 요청 필드 이름으로 낸다. 12번(방문 기록 저장)은 {@code vehicle.modelYear}, 39번(방문 접수)은 {@code modelYear}다.
     * 주행거리 오류의 필드는 항상 {@code mileage}.
     */
    void applyVisit(long shopId, long vehicleId, Integer modelYear, Integer mileage, String modelYearField);

    // ---- 고객·차량 비활성화·삭제 (F-CUS-10, API 43~47). screen/lifecycle이 아래 순서로 부른다 ----
    // lock…For…: 대상 행을 잠그고(차량 id 오름차순 → 고객) 지금 상태를 확인한다. 소속 404 → 지금 상태 409 순서다.
    // 주의: lock…For…는 그 트랜잭션의 첫 customer 조회여야 한다. 앞에서 getOwnedCustomer 같은 일반 읽기를 하면 영속성 컨텍스트의
    // 낡은 status를 볼 수 있다. 이어서 호출한 쪽이 이력·유효 예약(업무 조건)을 확인한 뒤 변경 메서드를 부른다. 모두 호출한 쪽의 트랜잭션에 참여한다.

    /** 고객 비활성화(43) 준비: 차량 → 고객을 잠그고 고객이 {@code ACTIVE}인지 확인한다(아니면 409 {@code INVALID_STATUS_TRANSITION}). 차량은 id 오름차순. */
    CustomerRef lockCustomerForDeactivate(long shopId, long customerId);

    /** 고객 활성화(44) 준비: 고객이 {@code INACTIVE}인지 확인한다(활성이거나 익명화면 409 {@code INVALID_STATUS_TRANSITION}). */
    CustomerRef lockCustomerForActivate(long shopId, long customerId);

    /** 고객 삭제(45) 준비: 익명화 고객이면 409 {@code INVALID_STATUS_TRANSITION}. 차량은 id 오름차순. */
    CustomerRef lockCustomerForDelete(long shopId, long customerId);

    /** 차량 비활성화(46) 준비: 차량 → 고객을 잠그고 차량이 활성이고 고객이 {@code ACTIVE}인지 확인한다(아니면 409 {@code INVALID_STATUS_TRANSITION}). */
    VehicleRef lockVehicleForDeactivate(long shopId, long vehicleId);

    /** 차량 활성화(47) 준비: 차량이 비활성이고 고객이 {@code ACTIVE}인지 확인한다(아니면 409 {@code INVALID_STATUS_TRANSITION}). */
    VehicleRef lockVehicleForActivate(long shopId, long vehicleId);

    /**
     * 연락 결과 기록(API 29) 준비: 고객 행을 잠그고 돌려준다. 없거나 다른 정비소 고객이면 404 {@code NOT_FOUND}. 잠금은 트랜잭션 종료까지
     * 유지되므로, 같은 고객을 익명화(49)하는 요청과 겹쳐도 판정(익명화 여부)과 저장 사이에 상태가 바뀌지 않는다. 비활성·익명화 여부는
     * 판단하지 않고 {@code status}만 돌려준다(익명화면 409는 호출하는 쪽이 낸다). 돌려주는 {@code CustomerRef.vehicles}는 항상 빈 목록이다
     * ({@code getOwnedCustomer}와 달리 차량을 읽지 않으니 {@code status} 판정 말고는 쓰지 않는다). 차량은 잠그지 않는다(고객 행 하나만이라
     * 차량 → 고객 잠금 순서와 서로 기다리지 않는다). 이 트랜잭션의 첫 customer 조회여야 한다(위 주의와 같다).
     */
    CustomerRef lockCustomerForContact(long shopId, long customerId);

    /**
     * 고객 익명화(49) 준비: 차량(id 오름차순) → 고객을 잠그고 이미 익명화한 고객이면 409 {@code INVALID_STATUS_TRANSITION}이다
     * (비활성 고객은 통과). 소속 404 → 지금 상태 409 순서다. 이 트랜잭션의 첫 customer 조회여야 한다(위 주의와 같다).
     */
    RetentionCandidate lockCustomerForAnonymize(long shopId, long customerId);

    /**
     * 잠근 고객을 익명화하고 그 고객의 차량 번호를 {@code 익명-{vehicleId}}로 바꾼다 (D-82). 둘은 같은 트랜잭션이다. 이름·연락처·동의·
     * 상태·{@code anonymized_at}은 한 번의 저장으로 바뀐다. 되돌릴 수 없다. 5년 경과·유효 예약 확인은 호출한 쪽이 이미 했다.
     * 익명화 시각(초 단위, DB {@code DATETIME}과 같은 값)을 돌려준다. 동의가 켜져 있었으면 {@code staffId}(토큰)로 동의 이력을 1행 남긴다(P2-B5).
     */
    LocalDateTime anonymizeCustomer(long shopId, long staffId, long customerId);

    /** 잠근 고객을 {@code INACTIVE}로 바꾼다. 차량의 {@code active}는 바꾸지 않는다. 바뀐 상태를 돌려준다. */
    CustomerStatus deactivateCustomer(long shopId, long customerId);

    /** 잠근 고객을 {@code ACTIVE}로 바꾼다. 바뀐 상태를 돌려준다. */
    CustomerStatus activateCustomer(long shopId, long customerId);

    /** 잠근 고객과 그 고객의 차량을 모두 지운다(차량 → 고객 순, 같은 트랜잭션). 이력이 없다는 확인은 호출한 쪽이 이미 했다. */
    void deleteCustomerWithVehicles(long shopId, long customerId);

    /** 잠근 차량을 비활성으로 바꾼다. 바뀐 {@code active}(false)를 돌려준다. */
    boolean deactivateVehicle(long shopId, long vehicleId);

    /** 잠근 차량을 활성으로 바꾼다. 바뀐 {@code active}(true)를 돌려준다. */
    boolean activateVehicle(long shopId, long vehicleId);

    /**
     * 차량의 연식이나 최근 주행거리가 비어 있으면 첫 저장·접수 때 요청에 있어야 한다는 규칙의 한 곳 (D-58, 08 12·39).
     * 차량 값이 비어 있는데 요청에도 없으면 400 {@code INVALID_INPUT}이고, 둘 다 비었으면 둘 다 알린다. 값의 범위는
     * 여기서 보지 않는다(그건 {@code applyVisit}).
     *
     * @param modelYearField 연식 오류의 필드 이름 (12번은 {@code vehicle.modelYear}, 39번은 {@code modelYear})
     */
    static void requireVehicleInfo(VehicleRef vehicle, Integer modelYear, Integer mileage, String modelYearField) {
        List<FieldErrorDetail> errors = new ArrayList<>();
        if (vehicle.modelYear() == null && modelYear == null) {
            errors.add(new FieldErrorDetail(modelYearField, "차량의 연식이 비어 있어 입력해 주세요."));
        }
        if (vehicle.latestMileage() == null && mileage == null) {
            errors.add(new FieldErrorDetail("mileage", "차량의 주행거리가 비어 있어 입력해 주세요."));
        }
        if (!errors.isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, errors, null, null);
        }
    }
}
