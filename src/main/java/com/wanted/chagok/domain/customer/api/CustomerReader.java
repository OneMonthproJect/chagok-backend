package com.wanted.chagok.domain.customer.api;

import com.wanted.chagok.global.web.PageLimit;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * customer가 다른 도메인에 주는 읽기 계약 (maintenance 7-2, reservation 11-1, screen이 쓴다).
 * 구현은 {@code CustomerService}. 기존 메서드는 바꾸지 않고 메서드를 더한다 (CONVENTIONS 3장).
 */
public interface CustomerReader {

    /**
     * 차량이 우리 정비소 것인지 확인하고 돌려준다. 없거나 다른 정비소 차량이면 404 {@code NOT_FOUND} (08 X4, D-12).
     * 차량 소속 확인은 이 메서드 한 곳이다.
     */
    VehicleRef getOwnedVehicle(long shopId, long vehicleId);

    /**
     * 차량 여러 대의 차량·고객 요약을 한 번에 조회한다 (건별 호출 금지, N+1 방지).
     * 없거나 다른 정비소 차량은 결과에 없다(오류 아님). 입력이 비어 있으면 빈 Map.
     */
    Map<Long, VehicleSummary> findVehicleSummaries(long shopId, Collection<Long> vehicleIds);

    /**
     * 고객이 우리 정비소 것인지 확인하고 고객 정보와 차량 목록을 한 번에 돌려준다 (API 07 고객 상세, screen/visit이 쓴다).
     * 없거나 다른 정비소 고객이면 404 {@code NOT_FOUND} (08 X1, D-12). 차량은 id 오름차순이고 차량이 없으면 빈 목록이다.
     * 연락처는 P0-핵심에서 전체 번호다 (D-40). screen이 고객 소속을 확인하는 진입점은 이 메서드다.
     */
    CustomerRef getOwnedCustomer(long shopId, long customerId);

    /**
     * 고객 한 명의 안내 수신 동의 이력을 최신순으로 돌려준다 (P2-B5, API 66). 없거나 다른 정비소 고객이면 404 {@code NOT_FOUND}(D-12).
     * 익명화된 고객도 조회한다(이력은 보존). 기록 시작 전의 기존 고객은 빈 목록일 수 있다.
     */
    List<ConsentHistoryEntry> findConsentHistory(long shopId, long customerId);

    /**
     * 안내 수신에 동의한({@code consent = true}) 활성 고객({@code ACTIVE})의 활성 차량({@code active = true}) 전체를 한 번에 돌려준다
     * (API 14 재점검 대상 목록, 04 F-TGT-01·F-CUS-10 K4). 비활성·익명화 고객과 비활성 차량은 나오지 않는다.
     * 미동의 고객의 차량은 나오지 않고, 동의 여부 판단은 이 메서드 한 곳이다(호출하는 쪽이 {@code consent}를 다시 걸러내지 않는다).
     * 차량은 id 오름차순이고 연락처는 P0-핵심에서 전체 번호다 (D-40). 그 정비소의 차량만 나온다(다른 정비소는 섞이지 않는다).
     *
     * <p>LIMIT: 쪽 나누기 없이 전부 돌려준다(API 14도 쪽 나누기가 없다). 정비소당 차량 수백 대 이하라고 가정한다.
     * 넘으면 항목 상태 계산 쪽과 함께 기간·쪽 나누기를 다시 정한다.
     *
     * @param shopId 로그인한 계정의 정비소 (요청 값이 아니다, 07 I-3)
     */
    List<VehicleSummary> findConsentedVehicles(long shopId);

    /**
     * 목록 응답(04·05·14·15)에 실을 연락처를 마스킹한다 (08 0.5, D-63 B07, F-CUS-07). 규칙은 이 메서드 한 곳이다 — 호출하는 쪽이
     * 규칙을 다시 만들거나, 목록이 아닌 응답(07·09·17·28)에 쓰지 않는다. 비어 있는 값은 그대로 돌려준다.
     */
    String maskPhone(String phone);

    /**
     * API 05 검색·목록 한 쪽 (08 05). {@code q}는 고객명·연락처·차량번호 일부(공백·하이픈 무시), 비우면 전체(최근 등록순).
     * 다른 정비소 고객은 shopId 조건으로 빠진다(X1). 차량은 고객마다 묶어 한 번에 읽는다.
     */
    default CustomerPage search(long shopId, String q, PageLimit limit) {
        return search(shopId, q, limit, false, true);
    }

    /**
     * {@link #search(long, String, PageLimit)}에 비활성 고객 포함 여부(08 05 {@code includeInactive}, F-CUS-10)와 등록순 방향(P2-E5
     * {@code sort=createdAt})을 더한 것. {@code includeInactive}가 {@code false}면 {@code ACTIVE}만, {@code true}면 {@code INACTIVE}도 나온다.
     * 익명화({@code ANONYMIZED}) 고객은 어느 쪽에서도 나오지 않는다. {@code newestFirst}면 최근 등록순(기존 05 기본), 아니면 오래된 순.
     * 요청 쪽이 마지막 쪽보다 크면 마지막 쪽을 돌려준다({@code page}가 실제 쪽).
     */
    CustomerPage search(long shopId, String q, PageLimit limit, boolean includeInactive, boolean newestFirst);

    /**
     * 05 검색 조건에 맞는 고객 전부(최근 등록순, 쪽 나누기 없음, 연락처 마스킹). 정렬 키가 다른 도메인 값(최근 방문·점검 예정 등)인 정렬을
     * 호출하는 쪽이 메모리에서 하기 위한 재료다 (P2-E5). LIMIT: 정비소당 고객 수백 명 단위 가정({@link #findRetentionCandidates}와 같다).
     */
    List<CustomerPage.Item> searchAll(long shopId, String q, boolean includeInactive);

    /**
     * 차량 목록(P2-E5 차량 보기, chagok-docs#335)의 재료: 그 정비소 차량 전부와 고객(이름·마스킹 연락처), 차량 id 내림차순(최근 등록순).
     * {@code includeInactive}가 {@code false}면 활성 고객({@code ACTIVE})의 활성 차량만, {@code true}면 비활성 차량·비활성 고객의 차량도 나온다.
     * 익명화 고객의 차량은 어느 쪽에서도 나오지 않는다(05와 같음). 검색·정렬은 호출하는 쪽이 한다.
     *
     * <p>LIMIT: 정비소당 차량 수백~수천 대 가정(전부 읽음, {@link #findVehicleCustomerIds}와 같다).
     */
    List<VehicleListRow> findVehicleRows(long shopId, boolean includeInactive);

    /** 검색어 없이 그 목록의 전체 고객 수 (05 {@code totalAll}, P2-E5). {@code includeInactive}는 {@link #search}와 같은 뜻이다. */
    long countCustomers(long shopId, boolean includeInactive);

    /**
     * 등록일(서버 {@code Clock}의 서울 날짜, 07 1장)이 {@code from}~{@code to}(둘 다 포함)인 그 정비소 고객 수 (F-STAT-01 신규, 08 8.2).
     */
    long countRegistered(long shopId, LocalDate from, LocalDate to);

    /**
     * 보관 기간 경과 목록(API 48)의 후보: 그 정비소의 {@code ACTIVE}·{@code INACTIVE} 고객 전부와 차량(비활성 차량 포함)이다.
     * 비활성 고객도 포함하고(08 8.4: 익명화할 수 있다) 익명화 고객은 나오지 않는다(K20). 판정은 호출하는 쪽이 한다.
     * 고객은 id 오름차순이다.
     *
     * <p>LIMIT: 기준일이 다른 도메인(방문)에서 계산돼 SQL로 걸러·정렬·쪽 나누기를 못 하므로 전부 돌려준다. 정비소당 고객 수백 명
     * 단위라고 가정한다(문서 근거 없음). 넘으면 방문일 집계를 쿼리로 내리는 방식을 결정 이슈로 정한다.
     */
    List<RetentionCandidate> findRetentionCandidates(long shopId);

    /**
     * 그 정비소 차량 전부의 차량 id → 고객 id (F-STAT-01 재방문 집계에서 방문을 고객으로 묶는 재료). 차량이 없으면 빈 Map.
     */
    Map<Long, Long> findVehicleCustomerIds(long shopId);

    /**
     * 운영 브리핑(P1-보완 04, API 57) 업무 목록용: 그 차량들 가운데 <b>활성 고객({@code ACTIVE})의 활성 차량</b>만 요약을 돌려준다.
     * 비활성·익명화 고객과 비활성 차량은 연락·예약할 수 없으므로 빠진다(동의 여부는 거르지 않는다). 입력이 비면 빈 Map.
     */
    Map<Long, VehicleSummary> findWorkableVehicleSummaries(long shopId, Collection<Long> vehicleIds);

    /**
     * 운영 분석 차량 지표(P2-E3, API 58 — chagok-docs#335 issuecomment-7381693062): 그 정비소 차량들의 모델·연식·최근 주행거리.
     * 다른 정비소 차량 id는 빠진다({@code shop_id} 조건). 입력이 비면 빈 Map. 연락처는 싣지 않는다.
     */
    Map<Long, VehicleRef> findVehicleRefs(long shopId, Collection<Long> vehicleIds);
}
