package com.wanted.chagok.domain.reservation.api;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * reservation이 다른 패키지에 주는 읽기 계약. 구현은 {@code domain.reservation}의 service가 한다.
 * 소비자는 {@code screen/target}(08 14번의 "예약 있음" 표시)과 {@code screen/booking}(08 17번 예약 상세 패널)이다
 * (CONVENTIONS 3장).
 *
 * <p>계약은 쓰이는 만큼만 둔다. 새 소비자가 필요한 메서드는 이 인터페이스에 <b>더한다</b>
 * (기존 메서드 시그니처는 바꾸지 않는다, CONVENTIONS 2장).
 */
public interface ReservationReader {

    /**
     * 차량별 "유효 예약"을 한 번에 돌려준다. 08 14번의 {@code activeReservation}이고, 같은 기준을 16번의
     * {@code RESERVATION_ACTIVE_EXISTS}도 쓴다 (D-22).
     *
     * <p>유효 예약 = 상태가 {@code RESERVED}이고 예약 날짜가 오늘 이후(오늘 포함), 또는 상태가 {@code IN_PROGRESS}(날짜와
     * 무관, D-52·R23). 오늘은 service가 {@code Clock}으로 계산한다(호출하는 쪽이 날짜를 넘기지 않는다).
     * 한 차량에 유효 예약이 1건을 넘지 않게 하는 것은 등록·변경 때 service의 규칙이다(D-22, DB 제약은 없고 동시 요청은 차량·직원 행을
     * 잠가 줄 세운다, D-88). 그래서 같은 차량이 둘 이상 나와도 예외 없이 가장 이른 예약 하나를 돌려준다.
     *
     * @param shopId     로그인한 계정의 정비소 (요청 값이 아니다, 07 I-3)
     * @param vehicleIds 확인할 차량. 비어 있으면 빈 맵
     * @return 유효 예약이 있는 차량만 키로 가진 맵. 없는 차량은 키가 없다
     */
    Map<Long, ReservationRef> findActiveByVehicleIds(long shopId, Collection<Long> vehicleIds);

    /**
     * 예약 한 건의 상세를 돌려준다 (예약 상세 패널, 08 17번). 없거나 다른 정비소 예약이면 404 {@code NOT_FOUND}이고 둘은
     * 구분하지 않는다(08 X3, D-12). 소속 확인은 이 메서드 한 곳이다(CONVENTIONS 4장).
     *
     * @param shopId        로그인한 계정의 정비소 (요청 값이 아니다, 07 I-3)
     * @param reservationId 예약 번호
     */
    ReservationDetail getOwnedDetail(long shopId, long reservationId);

    /**
     * 하루치 예약을 시각 순으로 돌려준다 (홈의 오늘 예약, 08 04번). 목록은 취소를 포함하고 건수는 취소를 뺀다(D-63 B05).
     * 차량·고객 요약과 예약 목적 이름은 한 번에 가져온다(건별 호출 금지, N+1 방지). 예약이 없으면 건수 0·빈 목록.
     *
     * <p>LIMIT: 쪽 나누기 없이 그날 전부를 돌려준다(08 15번과 같다). 정비소·하루 예약 수십 건 이하라고 가정한다.
     *
     * @param shopId 로그인한 계정의 정비소 (요청 값이 아니다, 07 I-3)
     * @param date   그 날짜 (호출하는 쪽이 {@code Clock}으로 구한 오늘 등)
     */
    ReservationDay findByDate(long shopId, LocalDate date);

    /**
     * 그 직원이 담당인 유효 예약 가운데 가장 이른 것을 돌려준다 (정비사 비활성화 API 50의 K10 확인, 08 0.3 {@code HAS_ACTIVE_RESERVATION}).
     * 유효 예약의 정의는 {@link #findActiveByVehicleIds}와 같다(예약 + 예약 날짜 ≥ 오늘, 또는 진행중). 취소·완료·노쇼와 날짜가 지난
     * 예약({@code RESERVED})은 세지 않는다. 없으면 빈 값.
     *
     * @param shopId     로그인한 계정의 정비소 (요청 값이 아니다, 07 I-3)
     * @param assigneeId 담당 직원 번호
     */
    Optional<ReservationRef> findEarliestActiveByAssignee(long shopId, long assigneeId);

    /**
     * 그 차량들에 예약이 상태와 무관하게(취소·방문 완료 포함) 하나라도 있는지. 고객 삭제(API 45)의 "이력 있음" 판정에 쓴다
     * (04 F-CUS-10 K11). 입력이 비어 있으면 false.
     */
    boolean existsAnyReservation(long shopId, Collection<Long> vehicleIds);

    /**
     * 운영 집계(P1-보완 04, API 57·58): 예약 일시가 {@code from} 이상 {@code toExclusive} 미만인 예약 전부(상태 무관). 기간 범위 조회
     * ({@code (shop_id, reserved_at)} 인덱스). 입력 기간 상한은 호출하는 쪽이 정한다.
     */
    List<ReservationStat> findStatsInPeriod(long shopId, LocalDateTime from, LocalDateTime toExclusive);

    /** 운영 집계(04): 그 차량들의 예약 전부(상태·날짜 무관). 입력이 비어 있으면 빈 목록. */
    List<ReservationStat> findStatsByVehicleIds(long shopId, Collection<Long> vehicleIds);

    /**
     * 「취소 후 미재예약」 판정 (04, 57·58 공통 — 계약 chagok-docs#317, 기준 PM 결정 chagok-docs#315 issuecomment-7368697732 ②).
     * {@code canceled} 중 취소 예약만 보고, 그 차량에서 가장 나중에 등록한 취소 예약을 <b>등록한 시각</b> 이후 등록된 취소·노쇼 아닌 예약도,
     * 그 취소 예약 날짜 이후 방문도 없으면 미재예약이다(취소 처리 시각 미사용). 차량 예약은 이 메서드가 한 번에 읽고,
     * 방문 날짜는 호출하는 쪽이 {@code maintenance.api findVisitDates}로 넘긴다.
     *
     * @return 미재예약 차량 → 기준 취소 예약, 기준 예약 시각이 늦은 순
     */
    Map<Long, ReservationStat> findCanceledNotRebooked(long shopId, Collection<ReservationStat> canceled,
                                                      Map<Long, List<LocalDate>> visitDates);

    /**
     * 「노쇼 후 미예약」의 예약·방문 판정 (P2-E2, 57 {@code NO_SHOW_NOT_FOLLOWED}, 계약 chagok-docs#335 issuecomment-7406155741 2장).
     * {@link #findCanceledNotRebooked}와 같은 판정 한 곳을 기준 예약만 노쇼로 바꿔 쓴다: {@code noShows} 중 노쇼 예약만 보고, 그 차량에서 가장 나중에
     * 등록한 노쇼 예약을 등록한 시각 이후 등록된 취소·노쇼 아닌 예약도, 그 노쇼 예약 날짜 이후 방문도 없으면 남긴다. 연락 기록으로 빼는 것은
     * 호출하는 쪽이 한다(이 도메인은 연락을 판정하지 않는다).
     *
     * @return 남은 차량 → 기준 노쇼 예약, 기준 예약 시각이 늦은 순
     */
    Map<Long, ReservationStat> findNoShowNotRebooked(long shopId, Collection<ReservationStat> noShows,
                                                    Map<Long, List<LocalDate>> visitDates);

    /**
     * 취소 시각(㉑ {@code canceled_at}) 기준 취소 집계 (58 {@code cancellations}, 계약 chagok-docs#317 issuecomment-7371208653).
     * {@code canceled} 중 취소 예약만 본다. 취소 시각이 없으면 {@code withoutTime}으로만 세고, 14일 안 재예약은 같은 차량에 등록 시각 ≥ 취소 시각인
     * 취소·노쇼 아닌 예약으로 가른다. 「취소 후 미재예약」({@link #findCanceledNotRebooked})과 다른 지표다. 차량 예약은 이 메서드가 한 번에 읽는다.
     */
    CancellationSummary summarizeCancellations(long shopId, Collection<ReservationStat> canceled);

    /**
     * 「연락 후 미예약」의 예약 쪽 판정 한 곳 (04, 57 {@code CONTACTED_NO_RESERVATION}·58 제안 R3 공통, chagok-docs#315 issuecomment-7368697732 ③).
     * 묶음(호출하는 쪽의 고객)마다 연락 시각과 차량들을 받아, 그 차량 중 하나라도 유효 예약({@link #findActiveByVehicleIds}와 같은 정의)이 있거나
     * 연락 시각 <b>뒤에 등록된</b> 예약(상태 무관)이 있는 묶음의 키를 돌려준다. 차량 예약은 이 메서드가 한 번에 읽는다.
     *
     * @param contactedAtByKey 묶음 키 → 연락 시각
     * @param vehiclesByKey    묶음 키 → 차량 id들(없으면 그 묶음은 예약이 없는 것으로 본다)
     * @return 예약이 있거나 생긴 묶음 키
     */
    Set<Long> findKeysBookedSince(long shopId, Map<Long, LocalDateTime> contactedAtByKey, Map<Long, List<Long>> vehiclesByKey);

    /** 운영 브리핑(57): 「처리 필요」 예약 — {@code RESERVED}인데 예약 시각이 지금보다 이전(D-23, {@code Reservation.needsAction}과 같은 판정). */
    List<ReservationStat> findNeedsAction(long shopId);

    /**
     * 그 차량들의 최근 12개월 노쇼 횟수 (P2-B2a, 08 07·17의 {@code noShowCount}). 상태가 {@code NO_SHOW}인 예약만 세고, 예약 날짜가
     * (서버 {@code Clock}의 서울 오늘 − 12개월, {@code minusMonths}) 00:00 이후면 센다(그 날짜 당일 포함, 전날 제외).
     * 기준일은 service가 구하므로 호출하는 쪽이 날짜를 넘기지 않는다. 입력이 비어 있으면 0. 차량은 호출하는 쪽이 같은 정비소의
     * 한 고객 차량으로 모아 넘긴다(고객 단위 합산, 비활성 차량 포함).
     */
    int countRecentNoShows(long shopId, Collection<Long> vehicleIds);
    /** 연락 기록과 연결된 예약 (P2-E2 3단계, API 58 {@code contactReservations}). 그 정비소 것만, 입력이 비면 빈 목록. */
    List<ReservationStat> findStatsByContactLogIds(long shopId, Collection<Long> contactLogIds);
}
