package com.wanted.chagok.domain.maintenance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.wanted.chagok.domain.account.api.StaffReader;
import com.wanted.chagok.domain.customer.api.CustomerReader;
import com.wanted.chagok.domain.item.api.ItemReader;
import com.wanted.chagok.domain.item.api.ItemRef;
import com.wanted.chagok.domain.maintenance.api.MaintenanceRecordRef;
import com.wanted.chagok.domain.maintenance.api.VisitRef;
import com.wanted.chagok.domain.maintenance.dto.VisitFilter;
import com.wanted.chagok.domain.maintenance.dto.VisitListResponse;
import com.wanted.chagok.domain.maintenance.entity.MaintenanceRecord;
import com.wanted.chagok.domain.maintenance.entity.RecordType;
import com.wanted.chagok.domain.maintenance.repository.MaintenanceRecordRepository;
import com.wanted.chagok.domain.maintenance.repository.MaintenanceRecordRow;
import com.wanted.chagok.domain.maintenance.repository.MaintenanceVisitRow;
import com.wanted.chagok.domain.maintenance.service.MaintenanceService;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.global.web.PageLimit;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * {@code MaintenanceService} 단위 테스트 — Repository·다른 도메인 계약은 가짜(DB 없음). 방문 묶음·정렬·쪽 나누기·404 순서를 본다.
 * Entity ↔ V1 {@code validate}와 정비소 격리 쿼리는 DB가 필요해 {@code MaintenanceServiceDbTest}(dbTest)에서 본다.
 */
@ExtendWith(MockitoExtension.class)
class MaintenanceServiceTest {

    private static final long SHOP = 7L;
    private static final long VEHICLE = 3L;

    @Mock
    private MaintenanceRecordRepository repository;

    @Mock
    private com.wanted.chagok.domain.maintenance.repository.MaintenanceRecordRevisionRepository revisions;

    @Mock
    private CustomerReader customers;

    @Mock
    private com.wanted.chagok.domain.customer.api.CustomerWriter vehicleWriter;

    @Mock
    private ItemReader items;

    @Mock
    private StaffReader staff;

    private MaintenanceService service() {
        return new MaintenanceService(repository, revisions, customers, vehicleWriter, items, staff,
            org.mockito.Mockito.mock(com.wanted.chagok.domain.part.api.PartUsageWriter.class),
            org.mockito.Mockito.mock(com.wanted.chagok.domain.part.api.PartUsageReader.class),
            java.time.Clock.fixed(java.time.Instant.parse("2026-11-25T03:00:00Z"), java.time.ZoneId.of("Asia/Seoul")));
    }

    /** findRecordsByVehicle은 엔티티 대신 칸만 읽는다(영역 1) — 같은 기록을 저장소가 돌려주는 행 모양으로 바꾼다. */
    private static List<MaintenanceRecordRow> rows(MaintenanceRecord... records) {
        return java.util.Arrays.stream(records)
            .map(r -> new MaintenanceRecordRow(r.getId(), r.getVehicleId(), r.getServiceItemId(), r.getRecordDate(), r.getMileage(),
                r.getRecordType(), r.getCreatedAt(), r.getMemo(), r.getInspectResult()))
            .toList();
    }

    private static MaintenanceRecord record(long id, String visitKey, long itemId, String date, Integer mileage,
        RecordType type, String savedAt) {
        try {
            var ctor = MaintenanceRecord.class.getDeclaredConstructor();
            ctor.setAccessible(true);
            MaintenanceRecord r = ctor.newInstance();
            ReflectionTestUtils.setField(r, "id", id);
            ReflectionTestUtils.setField(r, "shopId", SHOP);
            ReflectionTestUtils.setField(r, "vehicleId", VEHICLE);
            ReflectionTestUtils.setField(r, "serviceItemId", itemId);
            ReflectionTestUtils.setField(r, "visitKey", visitKey);
            ReflectionTestUtils.setField(r, "recordDate", LocalDate.parse(date));
            ReflectionTestUtils.setField(r, "mileage", mileage);
            ReflectionTestUtils.setField(r, "recordType", type);
            ReflectionTestUtils.setField(r, "source", type.isExternal() ? "CUSTOMER_STATEMENT" : "SHOP");
            ReflectionTestUtils.setField(r, "staffId", 11L);
            ReflectionTestUtils.setField(r, "createdAt", LocalDateTime.parse(savedAt));
            ReflectionTestUtils.setField(r, "version", 0);
            return r;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static ItemRef item(long id, String name) {
        return new ItemRef(id, "CODE_" + id, name, 6, 10_000, true, (int) id);
    }

    private void stubItems() {
        when(items.findItems(anyLong(), any())).thenReturn(Map.of(1L, item(1, "엔진오일"), 2L, item(2, "에어클리너")));
    }

    @Test
    @DisplayName("API 11: visit_key로 묶어 visitDate 내림차순, 같은 날이면 나중에 저장한 방문이 먼저, 쪽 수는 방문 묶음 기준")
    void listVisits_groupsAndSorts() {
        when(repository.findByShopIdAndVehicleId(SHOP, VEHICLE)).thenReturn(List.of(
            record(1, "v-old", 1, "2026-05-14", 10_000, RecordType.REPLACE, "2026-05-14T10:00:00"),
            record(2, "v-same-early", 1, "2026-10-24", null, RecordType.REPLACE, "2026-10-24T09:00:00"),
            record(3, "v-same-late", 1, "2026-10-24", 30_000, RecordType.REPLACE, "2026-10-24T15:00:00"),
            record(4, "v-same-late", 2, "2026-10-24", 30_000, RecordType.INSPECT, "2026-10-24T15:00:00")));
        stubItems();
        when(staff.findNames(SHOP, Set.of(11L))).thenReturn(Map.of(11L, "김정비"));

        VisitListResponse result = service().listVisits(SHOP, VEHICLE, PageLimit.of(null, null));

        assertThat(result.items()).extracting(VisitRef::staffName).containsOnly("김정비");
        assertThat(result.items()).extracting(VisitRef::visitKey).containsExactly("v-same-late", "v-same-early", "v-old");
        assertThat(result.totalElements()).isEqualTo(3);
        assertThat(result.totalPages()).isEqualTo(1);
        VisitRef latest = result.items().get(0);
        assertThat(latest.mileage()).isEqualTo(30_000);
        assertThat(latest.records()).extracting(VisitRef.VisitRecord::recordId).containsExactly(3L, 4L);
        assertThat(latest.records()).extracting(VisitRef.VisitRecord::itemName).containsExactly("엔진오일", "에어클리너");
        assertThat(latest.records()).extracting(VisitRef.VisitRecord::type).containsExactly("REPLACE", "INSPECT");
    }

    @Test
    @DisplayName("API 11·17: Entity의 source·inspectResult를 그대로 옮겨 담는다 (#110 PR-B)")
    void listVisits_mapsSourceAndInspectResult() {
        MaintenanceRecord inspect = record(2, "v", 2, "2026-10-24", null, RecordType.INSPECT, "2026-10-24T10:00:00");
        ReflectionTestUtils.setField(inspect, "inspectResult", "CAUTION");
        when(repository.findByShopIdAndVehicleId(SHOP, VEHICLE)).thenReturn(List.of(
            record(1, "v", 1, "2026-10-24", null, RecordType.REPLACE, "2026-10-24T10:00:00"),
            inspect,
            record(3, "e", 1, "2026-06-01", null, RecordType.EXTERNAL, "2026-10-25T10:00:00")));
        stubItems();
        when(staff.findNames(SHOP, Set.of(11L))).thenReturn(Map.of(11L, "김정비"));

        VisitListResponse result = service().listVisits(SHOP, VEHICLE, PageLimit.of(null, null));

        List<VisitRef.VisitRecord> all = result.items().stream().flatMap(v -> v.records().stream()).toList();
        assertThat(all).extracting(VisitRef.VisitRecord::recordId).containsExactlyInAnyOrder(1L, 2L, 3L);
        assertThat(all).filteredOn(r -> r.recordId() == 1).singleElement()
            .satisfies(r -> { assertThat(r.source()).isEqualTo("SHOP"); assertThat(r.inspectResult()).isNull(); });
        assertThat(all).filteredOn(r -> r.recordId() == 2).singleElement()
            .satisfies(r -> { assertThat(r.source()).isEqualTo("SHOP"); assertThat(r.inspectResult()).isEqualTo("CAUTION"); });
        assertThat(all).filteredOn(r -> r.recordId() == 3).singleElement()
            .satisfies(r -> { assertThat(r.source()).isEqualTo("CUSTOMER_STATEMENT"); assertThat(r.inspectResult()).isNull(); });
    }

    @Test
    @DisplayName("API 11: 쪽 나누기는 방문 묶음 수 기준이고 범위를 넘는 쪽은 마지막 쪽 (P2-E5 규약)")
    void listVisits_paging() {
        when(repository.findByShopIdAndVehicleId(SHOP, VEHICLE)).thenReturn(List.of(
            record(1, "a", 1, "2026-01-01", null, RecordType.REPLACE, "2026-01-01T10:00:00"),
            record(2, "b", 1, "2026-02-01", null, RecordType.REPLACE, "2026-02-01T10:00:00"),
            record(3, "c", 1, "2026-03-01", null, RecordType.REPLACE, "2026-03-01T10:00:00")));
        stubItems();

        VisitListResponse second = service().listVisits(SHOP, VEHICLE, PageLimit.of(1, 1));
        assertThat(second.items()).extracting(VisitRef::visitKey).containsExactly("b");
        assertThat(second.totalElements()).isEqualTo(3);
        assertThat(second.totalPages()).isEqualTo(3);

        VisitListResponse beyond = service().listVisits(SHOP, VEHICLE, PageLimit.of(9, 1));
        assertThat(beyond.page()).isEqualTo(2);
        assertThat(beyond.items()).extracting(VisitRef::visitKey).containsExactly("a");
        assertThat(beyond.totalElements()).isEqualTo(3);
        // visitCount는 쪽과 관계없는 차량 전체 값 (chagok-docs#317 ⑳)
        assertThat(second.visitCount()).isEqualTo(3);
        assertThat(beyond.visitCount()).isEqualTo(3);
    }

    @Test
    @DisplayName("API 11 visitCount(chagok-docs#317 ⑳): 외부 기록만 있는 방문은 세지 않고(POL-45), totalElements(묶음 수)와 따로, countVisits와 같은 값")
    void listVisits_visitCountExcludesExternalOnly() {
        when(repository.findByShopIdAndVehicleId(SHOP, VEHICLE)).thenReturn(List.of(
            record(1, "shop", 1, "2026-10-24", 30_000, RecordType.REPLACE, "2026-10-24T10:00:00"),
            record(2, "mixed", 1, "2026-08-01", null, RecordType.EXTERNAL, "2026-08-01T10:00:00"),
            record(3, "mixed", 2, "2026-08-01", 20_000, RecordType.INSPECT, "2026-08-01T10:00:00"),
            record(4, "external-only", 1, "2026-03-01", null, RecordType.EXTERNAL, "2026-08-02T10:00:00")));
        stubItems();

        VisitListResponse result = service().listVisits(SHOP, VEHICLE, PageLimit.of(null, null));

        assertThat(result.totalElements()).isEqualTo(3);
        assertThat(result.visitCount()).isEqualTo(2);
        assertThat(result.visitCount()).isEqualTo(service().countVisits(SHOP, VEHICLE));
    }

    /** 필터 시험 공통: 방문 3개 — 10-24(엔진오일·에어클리너, 담당 11·12), 08-01(에어클리너), 03-01(외부만, 엔진오일) */
    private void stubThreeVisits() {
        MaintenanceRecord oilLate = record(1, "late", 1, "2026-10-24", 30_000, RecordType.REPLACE, "2026-10-24T10:00:00");
        MaintenanceRecord airLate = record(2, "late", 2, "2026-10-24", 30_000, RecordType.INSPECT, "2026-10-24T10:00:00");
        ReflectionTestUtils.setField(airLate, "staffId", 12L);
        when(repository.findByShopIdAndVehicleId(SHOP, VEHICLE)).thenReturn(List.of(
            oilLate, airLate,
            record(3, "mid", 2, "2026-08-01", 20_000, RecordType.REPLACE, "2026-08-01T10:00:00"),
            record(4, "old", 1, "2026-03-01", null, RecordType.EXTERNAL, "2026-08-02T10:00:00")));
    }

    @Test
    @DisplayName("API 11 필터(chagok-docs#317 03-2) 항목: 그 항목 기록이 있는 방문만, 방문 안 기록도 그 항목만, 방문 머리 값(방문일·주행거리·담당)은 그대로")
    void listVisits_itemFilterKeepsVisitHeader() {
        stubThreeVisits();
        when(items.findItems(anyLong(), any())).thenReturn(Map.of(2L, item(2, "에어클리너")));
        when(staff.findNames(anyLong(), any())).thenReturn(Map.of(11L, "김정비", 12L, "이정비"));

        VisitListResponse result = service().listVisits(SHOP, VEHICLE, PageLimit.of(null, null), new VisitFilter(2L, null, null));

        assertThat(result.items()).extracting(VisitRef::visitKey).containsExactly("late", "mid");
        VisitRef late = result.items().get(0);
        assertThat(late.records()).extracting(VisitRef.VisitRecord::recordId).containsExactly(2L);
        // 머리 값은 거르기 전 묶음 전체 기준: 첫 기록(엔진오일, 담당 11)이 빠져도 담당 이름은 김정비
        assertThat(late.visitDate()).isEqualTo(LocalDate.parse("2026-10-24"));
        assertThat(late.mileage()).isEqualTo(30_000);
        assertThat(late.staffName()).isEqualTo("김정비");
        assertThat(result.totalElements()).isEqualTo(2);
        assertThat(result.totalPages()).isEqualTo(1);
        assertThat(result.recordCount()).isEqualTo(2);
        assertThat(result.visitCount()).isEqualTo(2); // 필터와 무관(외부만 있는 old 제외)
    }

    @Test
    @DisplayName("API 11 필터 기간: 방문일 기준 둘 다 포함, 하나만 줘도 되고, 항목과 함께 쓸 수 있다")
    void listVisits_dateFilterInclusive() {
        stubThreeVisits();
        stubItems();

        VisitListResponse between = service().listVisits(SHOP, VEHICLE, PageLimit.of(null, null),
            new VisitFilter(null, LocalDate.parse("2026-08-01"), LocalDate.parse("2026-10-24")));
        assertThat(between.items()).extracting(VisitRef::visitKey).containsExactly("late", "mid");
        assertThat(between.recordCount()).isEqualTo(3);

        VisitListResponse fromOnly = service().listVisits(SHOP, VEHICLE, PageLimit.of(null, null),
            new VisitFilter(null, LocalDate.parse("2026-10-24"), null));
        assertThat(fromOnly.items()).extracting(VisitRef::visitKey).containsExactly("late");

        VisitListResponse toOnly = service().listVisits(SHOP, VEHICLE, PageLimit.of(null, null),
            new VisitFilter(null, null, LocalDate.parse("2026-03-01")));
        assertThat(toOnly.items()).extracting(VisitRef::visitKey).containsExactly("old");

        VisitListResponse oilUntilAug = service().listVisits(SHOP, VEHICLE, PageLimit.of(null, null),
            new VisitFilter(1L, null, LocalDate.parse("2026-08-31")));
        assertThat(oilUntilAug.items()).extracting(VisitRef::visitKey).containsExactly("old");
        assertThat(oilUntilAug.visitCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("API 11 필터: 쪽 나누기·totalElements는 거른 결과 기준(받은 쪽만 거르지 않음)")
    void listVisits_filterPagesOnServer() {
        stubThreeVisits();
        stubItems();

        VisitListResponse second = service().listVisits(SHOP, VEHICLE, PageLimit.of(1, 1), new VisitFilter(2L, null, null));

        assertThat(second.items()).extracting(VisitRef::visitKey).containsExactly("mid");
        assertThat(second.totalElements()).isEqualTo(2);
        assertThat(second.totalPages()).isEqualTo(2);
        assertThat(second.recordCount()).isEqualTo(2); // 쪽이 아니라 거른 결과 전체의 기록 수
    }

    @Test
    @DisplayName("API 11 필터: 없는 항목 id면 빈 결과(400 아님), 필터 없으면 recordCount는 전체 기록 수")
    void listVisits_unknownItemEmptyAndRecordCountWithoutFilter() {
        stubThreeVisits();
        stubItems();

        VisitListResponse none = service().listVisits(SHOP, VEHICLE, PageLimit.of(null, null), new VisitFilter(999L, null, null));
        assertThat(none.items()).isEmpty();
        assertThat(none.totalElements()).isZero();
        assertThat(none.recordCount()).isZero();
        assertThat(none.visitCount()).isEqualTo(2);

        VisitListResponse all = service().listVisits(SHOP, VEHICLE, PageLimit.of(null, null));
        assertThat(all.totalElements()).isEqualTo(3);
        assertThat(all.recordCount()).isEqualTo(4);
    }

    @Test
    @DisplayName("API 11 필터: from > to는 400 INVALID_INPUT(from) — 차량 소유 확인·조회보다 먼저")
    void listVisits_fromAfterToRejectedFirst() {
        assertThatThrownBy(() -> service().listVisits(SHOP, VEHICLE, PageLimit.of(null, null),
            new VisitFilter(null, LocalDate.parse("2026-10-02"), LocalDate.parse("2026-10-01"))))
            .isInstanceOfSatisfying(BusinessException.class, e -> {
                assertThat(e.code()).isEqualTo(ErrorCode.INVALID_INPUT);
                assertThat(e.fieldErrors()).extracting(f -> f.field()).containsExactly("from");
            });
        verifyNoInteractions(customers, repository);
    }

    @Test
    @DisplayName("API 11 visitCount: 기록이 없으면 0")
    void listVisits_visitCountZeroWhenEmpty() {
        when(repository.findByShopIdAndVehicleId(SHOP, VEHICLE)).thenReturn(List.of());

        VisitListResponse result = service().listVisits(SHOP, VEHICLE, PageLimit.of(null, null));

        assertThat(result.items()).isEmpty();
        assertThat(result.totalElements()).isZero();
        assertThat(result.visitCount()).isZero();
    }

    @Test
    @DisplayName("API 11·17: records[].mileage는 그 행의 값 그대로(외부 null은 null, 0으로 바꾸지 않음), 방문 mileage는 외부가 아닌 행 id 순 첫 non-null (chagok-docs#174)")
    void listVisits_mapsRecordMileage() {
        when(repository.findByShopIdAndVehicleId(SHOP, VEHICLE)).thenReturn(List.of(
            record(1, "v", 1, "2026-10-24", null, RecordType.REPLACE, "2026-10-24T10:00:00"),
            record(2, "v", 2, "2026-10-24", 52_000, RecordType.INSPECT, "2026-10-24T10:00:00"),
            record(3, "v", 2, "2026-10-24", 53_000, RecordType.REPLACE, "2026-10-24T10:00:00"),
            record(4, "e", 1, "2026-06-01", 40_000, RecordType.EXTERNAL, "2026-10-25T10:00:00"),
            record(5, "e", 2, "2026-06-01", null, RecordType.EXTERNAL, "2026-10-25T10:00:00")));
        stubItems();
        when(staff.findNames(SHOP, Set.of(11L))).thenReturn(Map.of(11L, "김정비"));

        VisitListResponse result = service().listVisits(SHOP, VEHICLE, PageLimit.of(null, null));

        List<VisitRef.VisitRecord> all = result.items().stream().flatMap(v -> v.records().stream()).toList();
        assertThat(all).extracting(VisitRef.VisitRecord::recordId, VisitRef.VisitRecord::mileage)
            .containsExactlyInAnyOrder(tuple(1L, null), tuple(2L, 52_000), tuple(3L, 53_000), tuple(4L, 40_000), tuple(5L, null));
        // 방문 mileage: 외부가 아닌 행(1·2·3)을 id 순으로 보아 처음 non-null = 기록 2의 값. 외부만 있는 묶음은 그 기록 기준(4)
        assertThat(result.items()).filteredOn(v -> v.visitKey().equals("v")).singleElement()
            .satisfies(v -> assertThat(v.mileage()).isEqualTo(52_000));
        assertThat(result.items()).filteredOn(v -> v.visitKey().equals("e")).singleElement()
            .satisfies(v -> assertThat(v.mileage()).isEqualTo(40_000));
    }

    @Test
    @DisplayName("API 11: visitDate는 외부가 아닌 기록의 날짜, 외부만 있으면 그 날짜")
    void listVisits_visitDateIgnoresExternal() {
        when(repository.findByShopIdAndVehicleId(SHOP, VEHICLE)).thenReturn(List.of(
            record(1, "mixed", 1, "2026-03-01", 20_000, RecordType.REPLACE, "2026-10-01T10:00:00"),
            record(2, "mixed", 2, "2025-01-01", null, RecordType.EXTERNAL, "2026-10-01T10:00:00"),
            record(3, "ext-only", 2, "2026-06-01", null, RecordType.EXTERNAL, "2026-10-02T10:00:00")));
        stubItems();

        VisitListResponse result = service().listVisits(SHOP, VEHICLE, PageLimit.of(null, null));

        assertThat(result.items()).extracting(VisitRef::visitKey).containsExactly("ext-only", "mixed");
        assertThat(result.items().get(0).visitDate()).isEqualTo(LocalDate.parse("2026-06-01"));
        assertThat(result.items().get(1).visitDate()).isEqualTo(LocalDate.parse("2026-03-01"));
        assertThat(result.items().get(1).mileage()).isEqualTo(20_000);
    }

    @Test
    @DisplayName("API 11: 항목 이름은 한 번의 조회로 가져오고, 기록이 없으면 항목 조회 없이 빈 목록")
    void listVisits_oneItemQuery_andEmpty() {
        when(repository.findByShopIdAndVehicleId(SHOP, VEHICLE)).thenReturn(List.of(
            record(1, "a", 1, "2026-01-01", null, RecordType.REPLACE, "2026-01-01T10:00:00"),
            record(2, "b", 2, "2026-02-01", null, RecordType.REPLACE, "2026-02-01T10:00:00")));
        stubItems();
        service().listVisits(SHOP, VEHICLE, PageLimit.of(null, null));
        verify(items).findItems(SHOP, Set.of(1L, 2L));
    }

    @Test
    @DisplayName("API 11: 담당자 이름을 찾지 못해도 staffName은 null이 아닌 빈 문자열(08 11 필수 문자열)")
    void listVisits_missingStaffName() {
        when(repository.findByShopIdAndVehicleId(SHOP, VEHICLE)).thenReturn(List.of(
            record(1, "a", 1, "2026-01-01", null, RecordType.REPLACE, "2026-01-01T10:00:00")));
        stubItems();
        when(staff.findNames(SHOP, Set.of(11L))).thenReturn(Map.of());

        VisitListResponse result = service().listVisits(SHOP, VEHICLE, PageLimit.of(null, null));

        assertThat(result.items()).extracting(VisitRef::staffName).containsExactly("");
    }

    @Test
    @DisplayName("API 11: 기록이 없는 차량은 items [] 이고 항목을 조회하지 않는다")
    void listVisits_noRecords() {
        when(repository.findByShopIdAndVehicleId(SHOP, VEHICLE)).thenReturn(List.of());

        VisitListResponse result = service().listVisits(SHOP, VEHICLE, PageLimit.of(null, null));

        assertThat(result.items()).isEmpty();
        assertThat(result.totalElements()).isZero();
        assertThat(result.totalPages()).isZero();
        verifyNoInteractions(items);
    }

    @Test
    @DisplayName("X2: 차량 소속 확인이 404를 던지면 기록을 조회하지 않는다")
    void listVisits_notOwnedVehicle() {
        when(customers.getOwnedVehicle(SHOP, VEHICLE)).thenThrow(new BusinessException(ErrorCode.NOT_FOUND));

        assertThatThrownBy(() -> service().listVisits(SHOP, VEHICLE, PageLimit.of(null, null)))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.NOT_FOUND));
        verifyNoInteractions(repository);
    }

    private static final String KEY = "5eed0000-0000-4000-8000-000000000015";

    @Test
    @DisplayName("API 55: 그 방문의 기록만 잠금 없는 조회로 읽어 11 items[] 한 줄과 같은 모양(방문일·주행거리·담당·기록)으로 돌려준다")
    void getVisit_mapsLikeListRow() {
        when(repository.findByShopIdAndVehicleIdAndVisitKey(SHOP, VEHICLE, KEY)).thenReturn(List.of(
            record(2, KEY, 2, "2026-10-24", 52_000, RecordType.INSPECT, "2026-10-24T10:00:00"),
            record(1, KEY, 1, "2026-10-24", null, RecordType.REPLACE, "2026-10-24T10:00:00")));
        stubItems();
        when(staff.findNames(SHOP, Set.of(11L))).thenReturn(Map.of(11L, "김정비"));

        VisitRef visit = service().getVisit(SHOP, VEHICLE, KEY);

        assertThat(visit.visitKey()).isEqualTo(KEY);
        assertThat(visit.visitDate()).isEqualTo(LocalDate.parse("2026-10-24"));
        assertThat(visit.mileage()).isEqualTo(52_000);
        assertThat(visit.staffName()).isEqualTo("김정비");
        assertThat(visit.records()).extracting(VisitRef.VisitRecord::recordId, VisitRef.VisitRecord::itemName)
            .containsExactly(tuple(1L, "엔진오일"), tuple(2L, "에어클리너"));
        verify(customers).getOwnedVehicle(SHOP, VEHICLE);
    }

    @Test
    @DisplayName("API 55: visitKey 형식이 UUID 36자가 아니면 400(field visitKey) — 차량 확인·조회보다 먼저")
    void getVisit_badKeyRejectedFirst() {
        for (String bad : new String[] {"", "abc", KEY.toUpperCase().replace('-', ' '), KEY + "0", "g" + KEY.substring(1)}) {
            assertThatThrownBy(() -> service().getVisit(SHOP, VEHICLE, bad))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.code()).isEqualTo(ErrorCode.INVALID_INPUT);
                    assertThat(e.fieldErrors()).extracting(f -> f.field()).containsExactly("visitKey");
                });
        }
        verifyNoInteractions(customers, repository);
    }

    @Test
    @DisplayName("API 55: 차량이 남의 것이면 404이고 기록을 조회하지 않으며, 그 차량에 그 방문이 없으면 404")
    void getVisit_notFound() {
        when(customers.getOwnedVehicle(SHOP, 99L)).thenThrow(new BusinessException(ErrorCode.NOT_FOUND));
        assertThatThrownBy(() -> service().getVisit(SHOP, 99L, KEY))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.NOT_FOUND));
        verifyNoInteractions(repository);

        when(repository.findByShopIdAndVehicleIdAndVisitKey(SHOP, VEHICLE, KEY)).thenReturn(List.of());
        assertThatThrownBy(() -> service().getVisit(SHOP, VEHICLE, KEY))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.NOT_FOUND));
        verifyNoInteractions(items);
    }

    @Test
    @DisplayName("findRecordsByVehicle: 기록이 없는 차량도 키가 있고, 기록일·저장 시각·id 오름차순, resetsCycle은 RecordType 한 곳 값")
    void findRecordsByVehicle_keysSortAndResetsCycle() {
        when(repository.findRowsByVehicleIds(SHOP, Set.of(VEHICLE, 99L))).thenReturn(rows(
            record(2, "b", 1, "2026-02-01", null, RecordType.INSPECT, "2026-02-01T10:00:00"),
            record(1, "a", 1, "2026-01-01", 1_000, RecordType.REPLACE, "2026-01-01T10:00:00")));

        Map<Long, List<MaintenanceRecordRef>> result = service().findRecordsByVehicle(SHOP, List.of(VEHICLE, 99L));

        assertThat(result.get(99L)).isEmpty();
        assertThat(result.get(VEHICLE)).extracting(MaintenanceRecordRef::recordId).containsExactly(1L, 2L);
        assertThat(result.get(VEHICLE)).extracting(MaintenanceRecordRef::resetsCycle).containsExactly(true, false);
        assertThat(result.get(VEHICLE)).extracting(MaintenanceRecordRef::type).containsExactly("REPLACE", "INSPECT");
        assertThat(service().findRecordsByVehicle(SHOP, List.of())).isEmpty();
    }

    @Test
    @DisplayName("(영역 1) findVisitDates: 방문 집계 행에서 외부만 있는 방문(방문일 null)은 빼고, 방문일 → 저장 시각 → 마지막 기록 id 내림차순. 기록 없는 차량은 빈 목록")
    void findVisitDates_fromVisitRows() {
        LocalDateTime t = LocalDateTime.parse("2026-03-01T10:00:00");
        when(repository.findVisitRows(SHOP, Set.of(VEHICLE, 99L), RecordType.EXTERNAL)).thenReturn(List.of(
            new MaintenanceVisitRow(VEHICLE, LocalDate.parse("2026-01-01"), t, 1),
            new MaintenanceVisitRow(VEHICLE, null, t.plusDays(90), 9),                       // 외부 기록만 있는 방문
            new MaintenanceVisitRow(VEHICLE, LocalDate.parse("2026-03-01"), t, 3),            // 같은 날 · 같은 저장 시각 → id 큰 쪽이 앞
            new MaintenanceVisitRow(VEHICLE, LocalDate.parse("2026-03-01"), t, 5),
            new MaintenanceVisitRow(VEHICLE, LocalDate.parse("2026-03-01"), t.plusHours(1), 2))); // 같은 날 · 늦게 저장 → 맨 앞

        Map<Long, List<LocalDate>> result = service().findVisitDates(SHOP, List.of(VEHICLE, 99L));

        assertThat(result.get(99L)).isEmpty();
        assertThat(result.get(VEHICLE)).containsExactly(LocalDate.parse("2026-03-01"), LocalDate.parse("2026-03-01"),
            LocalDate.parse("2026-03-01"), LocalDate.parse("2026-01-01"));
        assertThat(service().findVisitDates(SHOP, List.of())).isEmpty();
    }

    @Test
    @DisplayName("findRecordsByVehicle: 점검 결과(inspectResult)와 메모를 그대로 싣는다 — 거절·주의 꼬리표 판정의 재료 (#110)")
    void findRecordsByVehicle_carriesInspectResultAndMemo() {
        MaintenanceRecord inspect = record(2, "b", 1, "2026-02-01", null, RecordType.INSPECT, "2026-02-01T10:00:00");
        ReflectionTestUtils.setField(inspect, "inspectResult", "CAUTION");
        ReflectionTestUtils.setField(inspect, "memo", "앞 타이어 마모");
        MaintenanceRecord replace = record(1, "a", 1, "2026-01-01", 1_000, RecordType.REPLACE, "2026-01-01T10:00:00");
        when(repository.findRowsByVehicleIds(SHOP, Set.of(VEHICLE))).thenReturn(rows(inspect, replace));

        List<MaintenanceRecordRef> refs = service().findRecordsByVehicle(SHOP, List.of(VEHICLE)).get(VEHICLE);

        assertThat(refs).extracting(MaintenanceRecordRef::inspectResult).containsExactly(null, "CAUTION");
        assertThat(refs).extracting(MaintenanceRecordRef::memo).containsExactly(null, "앞 타이어 마모");
        assertThat(refs.get(1).isInspectCaution()).isTrue();
        assertThat(refs.get(0).isInspectCaution()).isFalse();
    }

    @Test
    @DisplayName("countVisits: 서로 다른 visit_key 수, 외부 기록만 있는 방문은 제외 (POL-45)")
    void countVisits_excludesExternalOnly() {
        when(repository.findByShopIdAndVehicleId(SHOP, VEHICLE)).thenReturn(List.of(
            record(1, "a", 1, "2026-01-01", null, RecordType.REPLACE, "2026-01-01T10:00:00"),
            record(2, "a", 2, "2026-01-01", null, RecordType.INSPECT, "2026-01-01T10:00:00"),
            record(3, "ext", 2, "2025-06-01", null, RecordType.EXTERNAL, "2026-02-01T10:00:00")));

        assertThat(service().countVisits(SHOP, VEHICLE)).isEqualTo(1);
    }

    @Test
    @DisplayName("findRecentVisits: 최신순 최대 limit회")
    void findRecentVisits_limit() {
        when(repository.findByShopIdAndVehicleId(SHOP, VEHICLE)).thenReturn(List.of(
            record(1, "a", 1, "2026-01-01", null, RecordType.REPLACE, "2026-01-01T10:00:00"),
            record(2, "b", 1, "2026-02-01", null, RecordType.REPLACE, "2026-02-01T10:00:00"),
            record(3, "c", 1, "2026-03-01", null, RecordType.REPLACE, "2026-03-01T10:00:00")));
        stubItems();

        assertThat(service().findRecentVisits(SHOP, VEHICLE, 2)).extracting(VisitRef::visitKey).containsExactly("c", "b");
        assertThat(service().findRecentVisits(SHOP, VEHICLE, 0)).isEmpty();
    }
}
