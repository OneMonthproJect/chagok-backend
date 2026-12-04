package com.wanted.chagok.screen.lifecycle.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.wanted.chagok.domain.contact.api.ContactWriter;
import com.wanted.chagok.domain.customer.api.CustomerReader;
import com.wanted.chagok.domain.customer.api.CustomerWriter;
import com.wanted.chagok.domain.customer.api.RetentionCandidate;
import com.wanted.chagok.domain.customer.api.VehicleRef;
import com.wanted.chagok.domain.maintenance.api.MaintenanceReader;
import com.wanted.chagok.domain.reservation.api.ReservationReader;
import com.wanted.chagok.domain.reservation.api.ReservationRef;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.global.web.PageLimit;
import com.wanted.chagok.global.web.SortSpec;
import com.wanted.chagok.screen.lifecycle.dto.RetentionDueResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

/** API 48·49 기준일·5년 판정과 조립 순서 (08 8.4, 04 F-CUS-11). DB 없이 각 {@code api}를 가짜로 둔다. */
class RetentionServiceTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 1);

    private final CustomerReader customerReader = mock(CustomerReader.class);
    private final CustomerWriter customerWriter = mock(CustomerWriter.class);
    private final MaintenanceReader maintenanceReader = mock(MaintenanceReader.class);
    private final ReservationReader reservationReader = mock(ReservationReader.class);
    private final ContactWriter contactWriter = mock(ContactWriter.class);
    private RetentionService service;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(TODAY.atTime(12, 0).atZone(SEOUL).toInstant(), SEOUL);
        service = new RetentionService(customerReader, customerWriter, maintenanceReader, reservationReader, contactWriter, clock);
    }

    private static VehicleRef vehicle(long id, long customerId) {
        return new VehicleRef(id, customerId, "차" + id, "K3", 2020, 1000);
    }

    private static RetentionCandidate candidate(long id, LocalDate registered, VehicleRef... vehicles) {
        return new RetentionCandidate(id, "고객" + id, registered, List.of(vehicles));
    }

    // ---------------------------------------------------------------- 5년 판정 (경계)

    @Test
    @DisplayName("기준일 + 5년 = 오늘이면 경과, 하루 모자라면 미경과")
    void boundary() {
        assertThat(RetentionService.isRetentionReached(TODAY.minusYears(5), TODAY)).isTrue();
        assertThat(RetentionService.isRetentionReached(TODAY.minusYears(5).plusDays(1), TODAY)).isFalse();
        assertThat(RetentionService.isRetentionReached(TODAY.minusYears(5).minusDays(1), TODAY)).isTrue();
    }

    @Test
    @DisplayName("2/29 기준일은 평년의 2/28로 맞춰 계산한다")
    void leapDay() {
        LocalDate base = LocalDate.of(2020, 2, 29);
        assertThat(RetentionService.isRetentionReached(base, LocalDate.of(2025, 2, 27))).isFalse();
        assertThat(RetentionService.isRetentionReached(base, LocalDate.of(2025, 2, 28))).isTrue();
    }

    @Test
    @DisplayName("기준일: 방문이 없으면 등록일, 차량이 여러 대면 가장 늦은 방문일")
    void baseDateRule() {
        RetentionCandidate none = candidate(1, LocalDate.of(2020, 5, 1), vehicle(10, 1));
        assertThat(RetentionService.baseDate(none, Map.of(10L, List.of())))
            .isEqualTo(new RetentionService.BaseDate(null, LocalDate.of(2020, 5, 1)));

        RetentionCandidate two = candidate(2, LocalDate.of(2019, 1, 1), vehicle(20, 2), vehicle(21, 2));
        Map<Long, List<LocalDate>> visits = Map.of(
            20L, List.of(LocalDate.of(2021, 3, 2), LocalDate.of(2020, 1, 1)),
            21L, List.of(LocalDate.of(2022, 7, 9)));
        assertThat(RetentionService.baseDate(two, visits))
            .isEqualTo(new RetentionService.BaseDate(LocalDate.of(2022, 7, 9), LocalDate.of(2022, 7, 9)));
    }

    // ---------------------------------------------------------------- 48

    @Test
    @DisplayName("48 경과 고객만 기준일 오름차순(같으면 id 오름차순)으로 나온다")
    void listFiltersAndSorts() {
        when(customerReader.findRetentionCandidates(1L)).thenReturn(List.of(
            candidate(1, TODAY.minusYears(6)),                       // 방문 없음, 등록일 6년 전 → 경과
            candidate(2, TODAY.minusYears(9), vehicle(20, 2)),       // 최근 방문 → 미경과
            candidate(3, TODAY.minusYears(7), vehicle(30, 3)),       // 방문 5년 전 정확히 → 경과
            candidate(4, TODAY.minusYears(6)),                       // 1과 같은 기준일
            candidate(5, TODAY.minusYears(5).plusDays(1))));         // 하루 모자람
        when(maintenanceReader.findVisitDates(anyLong(), anyCollection())).thenReturn(Map.of(
            20L, List.of(TODAY.minusDays(10)),
            30L, List.of(TODAY.minusYears(5))));

        RetentionDueResponse response = service.list(1L, null, PageLimit.of(null, null), sort(null));

        assertThat(response.items()).extracting(RetentionDueResponse.Item::customerId).containsExactly(1L, 4L, 3L);
        assertThat(response.items().get(0).lastVisitDate()).isNull();
        assertThat(response.items().get(0).baseDate()).isEqualTo(TODAY.minusYears(6));
        assertThat(response.items().get(2).lastVisitDate()).isEqualTo(TODAY.minusYears(5));
        assertThat(response.totalElements()).isEqualTo(3);
        assertThat(response.totalPages()).isEqualTo(1);
    }

    @Test
    @DisplayName("48 쪽 나누기: 쪽 크기대로 자르고 범위를 넘은 쪽은 마지막 쪽이다 (P2-E5 규약)")
    void listPaging() {
        when(customerReader.findRetentionCandidates(1L)).thenReturn(List.of(
            candidate(1, TODAY.minusYears(8)), candidate(2, TODAY.minusYears(7)), candidate(3, TODAY.minusYears(6))));
        when(maintenanceReader.findVisitDates(anyLong(), anyCollection())).thenReturn(Map.of());

        RetentionDueResponse second = service.list(1L, null, PageLimit.of(1, 2), sort(null));
        assertThat(second.items()).extracting(RetentionDueResponse.Item::customerId).containsExactly(3L);
        assertThat(second.totalElements()).isEqualTo(3);
        assertThat(second.totalPages()).isEqualTo(2);

        RetentionDueResponse beyond = service.list(1L, null, PageLimit.of(5, 2), sort(null));
        assertThat(beyond.page()).isEqualTo(1);
        assertThat(beyond.items()).extracting(RetentionDueResponse.Item::customerId).containsExactly(3L);
        assertThat(beyond.totalElements()).isEqualTo(3);
    }

    @Test
    @DisplayName("48 경과 고객이 없으면 빈 목록, totalPages 0")
    void listEmpty() {
        when(customerReader.findRetentionCandidates(1L)).thenReturn(List.of());
        when(maintenanceReader.findVisitDates(anyLong(), anyCollection())).thenReturn(Map.of());

        RetentionDueResponse response = service.list(1L, null, PageLimit.of(null, null), sort(null));

        assertThat(response.items()).isEmpty();
        assertThat(response.totalElements()).isZero();
        assertThat(response.totalPages()).isZero();
    }

    // ---------------------------------------------------------------- 49

    @Test
    @DisplayName("K6 5년 미경과면 RETENTION_NOT_REACHED이고 예약 확인도 저장도 하지 않는다")
    void anonymizeNotReached() {
        when(customerWriter.lockCustomerForAnonymize(1L, 7L))
            .thenReturn(candidate(7, TODAY.minusYears(5).plusDays(1), vehicle(70, 7)));
        when(maintenanceReader.findVisitDates(anyLong(), anyCollection())).thenReturn(Map.of());

        assertThatThrownBy(() -> service.anonymize(1L, 9L, 7L))
            .isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.code()).isEqualTo(ErrorCode.RETENTION_NOT_REACHED));
        verify(reservationReader, never()).findActiveByVehicleIds(anyLong(), anyCollection());
        verify(customerWriter, never()).anonymizeCustomer(anyLong(), anyLong(), anyLong());
        verify(contactWriter, never()).clearMemosForAnonymization(anyLong(), anyLong());
    }

    @Test
    @DisplayName("유효 예약이 있으면 HAS_ACTIVE_RESERVATION이고 저장하지 않는다 (5년 확인이 먼저)")
    void anonymizeActiveReservation() {
        when(customerWriter.lockCustomerForAnonymize(1L, 7L))
            .thenReturn(candidate(7, TODAY.minusYears(6), vehicle(70, 7)));
        when(maintenanceReader.findVisitDates(anyLong(), anyCollection())).thenReturn(Map.of());
        when(reservationReader.findActiveByVehicleIds(anyLong(), anyCollection()))
            .thenReturn(Map.of(70L, new ReservationRef(1L, 70L, TODAY.plusDays(3).atTime(10, 0))));

        assertThatThrownBy(() -> service.anonymize(1L, 9L, 7L))
            .isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.code()).isEqualTo(ErrorCode.HAS_ACTIVE_RESERVATION));
        verify(customerWriter, never()).anonymizeCustomer(anyLong(), anyLong(), anyLong());
        verify(contactWriter, never()).clearMemosForAnonymization(anyLong(), anyLong());
    }

    @Test
    @DisplayName("K7 조건을 만족하면 익명화하고 그 시각을 응답한다")
    void anonymizeSucceeds() {
        LocalDateTime at = LocalDateTime.of(2026, 12, 1, 12, 0, 0);
        when(customerWriter.lockCustomerForAnonymize(1L, 7L))
            .thenReturn(candidate(7, TODAY.minusYears(6), vehicle(70, 7)));
        when(maintenanceReader.findVisitDates(anyLong(), anyCollection())).thenReturn(Map.of());
        when(reservationReader.findActiveByVehicleIds(anyLong(), anyCollection())).thenReturn(Map.of());
        when(customerWriter.anonymizeCustomer(1L, 9L, 7L)).thenReturn(at);

        var response = service.anonymize(1L, 9L, 7L);

        assertThat(response.customerId()).isEqualTo(7L);
        assertThat(response.anonymizedAt()).isEqualTo(at);
        InOrder order = inOrder(customerWriter, contactWriter);
        order.verify(customerWriter).anonymizeCustomer(1L, 9L, 7L);
        order.verify(contactWriter).clearMemosForAnonymization(1L, 7L);
    }

    @Test
    @DisplayName("이미 익명화한 고객이면(잠금 단계의 409) 판정·저장까지 가지 않는다")
    void anonymizeAlreadyAnonymized() {
        when(customerWriter.lockCustomerForAnonymize(1L, 7L))
            .thenThrow(new BusinessException(ErrorCode.INVALID_STATUS_TRANSITION));

        assertThatThrownBy(() -> service.anonymize(1L, 9L, 7L))
            .isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_STATUS_TRANSITION));
        verify(maintenanceReader, never()).findVisitDates(anyLong(), any());
        verify(customerWriter, never()).anonymizeCustomer(anyLong(), anyLong(), anyLong());
    }

    // ---------------------------------------------------------------- P2-E5 검색·정렬·기준 (chagok-docs#335)

    private static SortSpec sort(String raw) {
        return SortSpec.parse(raw, RetentionService.SORTS, RetentionService.DEFAULT_SORT);
    }

    /** 1 김철수(등록 8년 전, 방문 6년 전) · 2 이영희(등록 7년 전, 방문 없음) · 3 박민수(등록 9년 전, 방문 없음) · 4 최근 방문(대상 아님) */
    private void fourCandidates() {
        when(customerReader.findRetentionCandidates(1L)).thenReturn(List.of(
            new RetentionCandidate(1, "김 철수", "010-1111-2222", TODAY.minusYears(8), List.of(vehicle(10, 1))),
            new RetentionCandidate(2, "이영희", "010-3333-4444", TODAY.minusYears(7), List.of()),
            new RetentionCandidate(3, "박민수", "010-5555-6666", TODAY.minusYears(9), List.of()),
            new RetentionCandidate(4, "김최근", "010-7777-8888", TODAY.minusYears(9), List.of(vehicle(40, 4)))));
        when(maintenanceReader.findVisitDates(anyLong(), anyCollection())).thenReturn(Map.of(
            10L, List.of(TODAY.minusYears(6)), 40L, List.of(TODAY.minusDays(3))));
    }

    @Test
    @DisplayName("48 q: 이름(공백 무시)·연락처(하이픈 무시) 일부, 결과는 경과 고객 안에서만, totalAll은 검색 없는 경과 수, 응답에 연락처 없음")
    void search() {
        fourCandidates();
        PageLimit limit = PageLimit.of(null, null);

        RetentionDueResponse byName = service.list(1L, "김\t철", limit, sort(null)); // 탭·공백도 무시(05와 같은 정규화)
        assertThat(byName.items()).extracting(RetentionDueResponse.Item::customerId).containsExactly(1L); // 4 김최근은 미경과
        assertThat(byName.totalElements()).isEqualTo(1);
        assertThat(byName.totalAll()).isEqualTo(3);

        assertThat(service.list(1L, "3333-44", limit, sort(null)).items())
            .extracting(RetentionDueResponse.Item::customerId).containsExactly(2L);
        assertThat(service.list(1L, "없는사람", limit, sort(null)).items()).isEmpty();
        assertThat(RetentionDueResponse.Item.class.getRecordComponents())
            .extracting(java.lang.reflect.RecordComponent::getName).doesNotContain("phone");
    }

    @Test
    @DisplayName("48 q: 대소문자 무시 — 05·74와 같은 정규화(#248), 소문자·대문자 검색어 모두 영문 이름을 찾는다")
    void searchIgnoresCase() {
        when(customerReader.findRetentionCandidates(1L)).thenReturn(List.of(
            new RetentionCandidate(1, "Kim Minsu", "010-1111-2222", TODAY.minusYears(8), List.of()),
            new RetentionCandidate(2, "이영희", "010-3333-4444", TODAY.minusYears(7), List.of())));
        when(maintenanceReader.findVisitDates(anyLong(), anyCollection())).thenReturn(Map.of());
        PageLimit limit = PageLimit.of(null, null);

        assertThat(service.list(1L, "kim", limit, sort(null)).items())
            .extracting(RetentionDueResponse.Item::customerId).containsExactly(1L);
        assertThat(service.list(1L, "KIMMIN", limit, sort(null)).items())
            .extracting(RetentionDueResponse.Item::customerId).containsExactly(1L);
    }

    @Test
    @DisplayName("48 sort: 기본 기준일 오름차순, 최근 방문순(방문 없음 맨 뒤·같으면 id 오름차순), 등록일·이름")
    void sorts() {
        fourCandidates();
        PageLimit limit = PageLimit.of(null, null);

        assertThat(service.list(1L, null, limit, sort(null)).items())
            .extracting(RetentionDueResponse.Item::customerId).containsExactly(3L, 2L, 1L);
        assertThat(service.list(1L, null, limit, sort("lastVisitDate")).items())
            .extracting(RetentionDueResponse.Item::customerId).containsExactly(1L, 2L, 3L);
        assertThat(service.list(1L, null, limit, sort("createdAt")).items())
            .extracting(RetentionDueResponse.Item::customerId).containsExactly(2L, 1L, 3L);
        assertThat(service.list(1L, null, limit, sort("name")).items())
            .extracting(RetentionDueResponse.Item::name).containsExactly("김 철수", "박민수", "이영희");
        assertThat(service.list(1L, null, limit, sort("baseDate,desc")).items())
            .extracting(RetentionDueResponse.Item::customerId).containsExactly(1L, 2L, 3L);
    }

    @Test
    @DisplayName("48 선정 기준을 응답에 싣는다: 5년, 마지막 방문일(없으면 등록일)")
    void criteria() {
        fourCandidates();
        RetentionDueResponse r = service.list(1L, null, PageLimit.of(null, null), sort(null));
        assertThat(r.criteria()).isEqualTo(new RetentionDueResponse.Criteria(5, "LAST_VISIT_OR_REGISTERED"));
    }
}
