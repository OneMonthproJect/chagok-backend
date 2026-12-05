package com.wanted.chagok.domain.maintenance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.wanted.chagok.domain.account.api.StaffReader;
import com.wanted.chagok.domain.customer.api.CustomerReader;
import com.wanted.chagok.domain.customer.api.CustomerWriter;
import com.wanted.chagok.domain.customer.api.VehicleRef;
import com.wanted.chagok.domain.item.api.ItemReader;
import com.wanted.chagok.domain.maintenance.dto.UsageInput;
import com.wanted.chagok.domain.maintenance.dto.VisitPartsRequest;
import com.wanted.chagok.domain.maintenance.dto.VisitPartsResponse;
import com.wanted.chagok.domain.maintenance.dto.VisitSaveRequest;
import com.wanted.chagok.domain.maintenance.dto.VisitSaveRequest.RecordInput;
import com.wanted.chagok.domain.maintenance.dto.VisitSaveResponse;
import com.wanted.chagok.domain.maintenance.entity.MaintenanceRecord;
import com.wanted.chagok.domain.maintenance.entity.RecordType;
import com.wanted.chagok.domain.maintenance.repository.MaintenanceRecordRepository;
import com.wanted.chagok.domain.maintenance.repository.MaintenanceRecordRevisionRepository;
import com.wanted.chagok.domain.maintenance.service.MaintenanceService;
import com.wanted.chagok.domain.part.api.PartUsageInput;
import com.wanted.chagok.domain.part.api.PartUsageMode;
import com.wanted.chagok.domain.part.api.PartUsageReader;
import com.wanted.chagok.domain.part.api.PartUsageRef;
import com.wanted.chagok.domain.part.api.PartUsageWriter;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.auth.StaffRole;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * API 83·84·12 {@code parts}의 maintenance 쪽 규칙 (chagok-docs#335 P2-E4 계약 2~4장, chagok-backend#235 2차) — Repository·다른 도메인 계약은
 * 가짜(DB 없음). 확인 순서(형식 → 소유 404 → 익명화 409 → 권한 403 → {@code part.api})와 방문 단위 권한(담당·3일)을 본다.
 * 재고 계산은 {@code PartUsageServiceTest}, 실제 잠금·롤백·격리는 {@code VisitPartsDbTest}가 본다. 오늘은 2026-11-25(Asia/Seoul)로 고정.
 */
@ExtendWith(MockitoExtension.class)
class VisitPartsServiceTest {

    private static final long SHOP = 7L;
    private static final long VEHICLE = 3L;
    private static final long OWNER_ID = 1L;
    private static final long MECHANIC_ID = 11L;
    private static final long OTHER_MECHANIC_ID = 12L;
    private static final String VISIT = "5eed0000-0000-4000-8000-000000000015";
    private static final LocalDate TODAY = LocalDate.parse("2026-11-25");

    private static final LoginStaff OWNER = new LoginStaff(OWNER_ID, SHOP, StaffRole.OWNER);
    private static final LoginStaff MECHANIC = new LoginStaff(MECHANIC_ID, SHOP, StaffRole.MECHANIC);

    @Mock
    private MaintenanceRecordRepository repository;

    @Mock
    private MaintenanceRecordRevisionRepository revisions;

    @Mock
    private CustomerReader customers;

    @Mock
    private CustomerWriter vehicleWriter;

    @Mock
    private ItemReader items;

    @Mock
    private StaffReader staff;

    @Mock
    private PartUsageWriter partWriter;

    @Mock
    private PartUsageReader partReader;

    private MaintenanceService service() {
        Clock clock = Clock.fixed(Instant.parse("2026-11-25T03:00:00Z"), ZoneId.of("Asia/Seoul"));
        return new MaintenanceService(repository, revisions, customers, vehicleWriter, items, staff, partWriter, partReader, clock);
    }

    /** 방문 기록 한 줄. {@code staffId}가 담당, {@code date}가 방문일(기준일). */
    private static MaintenanceRecord record(long id, long staffId, LocalDate date) {
        MaintenanceRecord r = MaintenanceRecord.record(SHOP, VEHICLE, id, VISIT, date, 50_000, RecordType.REPLACE, staffId, null,
            null);
        ReflectionTestUtils.setField(r, "id", id);
        ReflectionTestUtils.setField(r, "createdAt", date.atTime(9, 0));
        return r;
    }

    private void visitExists(MaintenanceRecord... rows) {
        when(repository.findByShopIdAndVehicleIdAndVisitKey(SHOP, VEHICLE, VISIT)).thenReturn(List.of(rows));
    }

    private void visitLocked(MaintenanceRecord... rows) {
        when(repository.findByShopIdAndVisitKeyOrderByIdAsc(SHOP, VISIT)).thenReturn(List.of(rows));
    }

    private static VisitPartsRequest parts(UsageInput... rows) {
        return new VisitPartsRequest(List.of(rows));
    }

    private static UsageInput usage(long partId, String quantity, String source) {
        return new UsageInput(partId, new BigDecimal(quantity), source);
    }

    private static PartUsageRef ref(long partId, String quantity, String source) {
        return new PartUsageRef(partId, "P-" + partId, "부품" + partId, "EA", new BigDecimal(quantity), source);
    }

    private static BusinessException thrown(Runnable call) {
        return (BusinessException) assertThatThrownBy(call::run).isInstanceOf(BusinessException.class).actual();
    }

    /** 84는 형식 검사(requireUsageFormat)를 먼저 부르므로, 막힌 경우는 「교체를 부르지 않음」으로 본다 */
    private void verifyNoReplace() {
        verify(partWriter, never()).replaceUsage(anyLong(), anyLong(), anyLong(), anyString(), anyList(), any(PartUsageMode.class));
    }

    // ---------- API 83 ----------

    @Test
    @DisplayName("83: 차량·방문 확인 뒤 사용 부품을 그대로 돌려준다(없으면 빈 배열)")
    void get_returnsUsage() {
        visitExists(record(1, MECHANIC_ID, TODAY));
        when(partReader.findUsage(SHOP, VISIT)).thenReturn(List.of(ref(5, "3", "STOCK"), ref(9, "1.5", "EXTERNAL")));

        VisitPartsResponse res = service().getVisitParts(SHOP, VEHICLE, VISIT);

        assertThat(res.visitKey()).isEqualTo(VISIT);
        assertThat(res.parts()).extracting(VisitPartsResponse.Usage::partId).containsExactly(5L, 9L);
        assertThat(res.parts().get(1)).extracting(VisitPartsResponse.Usage::partNo, VisitPartsResponse.Usage::unit,
            VisitPartsResponse.Usage::source).containsExactly("P-9", "EA", "EXTERNAL");

        when(partReader.findUsage(SHOP, VISIT)).thenReturn(List.of());
        assertThat(service().getVisitParts(SHOP, VEHICLE, VISIT).parts()).isEmpty();
    }

    @Test
    @DisplayName("83: visitKey 형식 400(field visitKey) — 아무것도 조회하지 않는다")
    void get_badVisitKey() {
        BusinessException e = thrown(() -> service().getVisitParts(SHOP, VEHICLE, "not-a-uuid"));

        assertThat(e.code()).isEqualTo(ErrorCode.INVALID_INPUT);
        assertThat(e.fieldErrors()).extracting(f -> f.field()).containsExactly("visitKey");
        verifyNoInteractions(customers, repository, partReader);
    }

    @Test
    @DisplayName("83: 그 차량에 없는 방문(다른 차량·다른 정비소 포함)은 404 — 부품을 읽지 않는다")
    void get_unknownVisitIs404() {
        when(repository.findByShopIdAndVehicleIdAndVisitKey(SHOP, VEHICLE, VISIT)).thenReturn(List.of());

        assertThat(thrown(() -> service().getVisitParts(SHOP, VEHICLE, VISIT)).code()).isEqualTo(ErrorCode.NOT_FOUND);
        verifyNoInteractions(partReader);
    }

    @Test
    @DisplayName("83: 다른 정비소 차량은 404(customer.api의 소유 확인) — 부품을 읽지 않는다")
    void get_otherShopVehicleIs404() {
        when(customers.getOwnedVehicle(SHOP, VEHICLE)).thenThrow(new BusinessException(ErrorCode.NOT_FOUND));

        assertThat(thrown(() -> service().getVisitParts(SHOP, VEHICLE, VISIT)).code()).isEqualTo(ErrorCode.NOT_FOUND);
        verifyNoInteractions(repository, partReader);
    }

    // ---------- API 84 ----------

    @Test
    @DisplayName("84 사장: 담당·기간과 관계없이 허용 — 익명화 확인(K22) → 방문 행 잠금 → part.api 교체(VISIT_EDIT, 토큰의 계정) 순서")
    void replace_ownerAnytime() {
        MaintenanceRecord old = record(1, MECHANIC_ID, TODAY.minusDays(30));
        visitLocked(old);
        when(partWriter.replaceUsage(anyLong(), anyLong(), anyLong(), anyString(), anyList(), any(PartUsageMode.class)))
            .thenReturn(List.of(ref(5, "3", "STOCK")));

        VisitPartsResponse res = service().replaceVisitParts(OWNER, VEHICLE, VISIT, parts(usage(5, "3", "STOCK")));

        var order = inOrder(vehicleWriter, repository, partWriter);
        order.verify(vehicleWriter).lockVehicleForRecordEdit(SHOP, VEHICLE);
        order.verify(repository).findByShopIdAndVisitKeyOrderByIdAsc(SHOP, VISIT);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<PartUsageInput>> inputs = ArgumentCaptor.forClass(List.class);
        order.verify(partWriter).replaceUsage(eq(SHOP), eq(OWNER_ID), eq(VEHICLE), eq(VISIT), inputs.capture(),
            eq(PartUsageMode.VISIT_EDIT));
        assertThat(inputs.getValue()).containsExactly(new PartUsageInput(5L, new BigDecimal("3"), "STOCK"));
        assertThat(res.visitKey()).isEqualTo(VISIT);
        assertThat(res.parts()).extracting(VisitPartsResponse.Usage::partId).containsExactly(5L);
    }

    @Test
    @DisplayName("84 정비사: 그 방문 담당이고 방문일 + 3일 이내면 허용(경계: 3일째까지)")
    void replace_mechanicAssigneeWithinThreeDays() {
        MaintenanceRecord mine = record(1, MECHANIC_ID, TODAY.minusDays(3));
        visitLocked(mine);
        when(partWriter.replaceUsage(anyLong(), anyLong(), anyLong(), anyString(), anyList(), any(PartUsageMode.class)))
            .thenReturn(List.of());

        service().replaceVisitParts(MECHANIC, VEHICLE, VISIT, parts());

        verify(partWriter).replaceUsage(eq(SHOP), eq(MECHANIC_ID), eq(VEHICLE), eq(VISIT), anyList(), eq(PartUsageMode.VISIT_EDIT));
    }

    @Test
    @DisplayName("84 정비사: 방문일 + 3일을 넘기면 403 EDIT_PERIOD_EXPIRED — part.api를 부르지 않는다")
    void replace_mechanicAfterPeriod() {
        MaintenanceRecord mine = record(1, MECHANIC_ID, TODAY.minusDays(4));
        visitLocked(mine);

        assertThat(thrown(() -> service().replaceVisitParts(MECHANIC, VEHICLE, VISIT, parts(usage(5, "1", "STOCK"))))
            .code()).isEqualTo(ErrorCode.EDIT_PERIOD_EXPIRED);
        verifyNoReplace();
    }

    @Test
    @DisplayName("84 정비사: 그 방문에 본인이 담당인 기록이 없으면 403 FORBIDDEN(기간보다 담당을 먼저 본다)")
    void replace_mechanicNotAssignee() {
        MaintenanceRecord others = record(1, OTHER_MECHANIC_ID, TODAY.minusDays(30));
        visitLocked(others);

        assertThat(thrown(() -> service().replaceVisitParts(MECHANIC, VEHICLE, VISIT, parts(usage(5, "1", "STOCK"))))
            .code()).isEqualTo(ErrorCode.FORBIDDEN);
        verifyNoReplace();
    }

    @Test
    @DisplayName("84 방문 단위 판정: 기록 중 하나라도 본인 담당이면 담당이고, 3일 기준일은 방문 기록들 중 가장 늦은 날이다")
    void replace_visitLevelAssigneeAndLatestBaseDate() {
        MaintenanceRecord mineOld = record(1, MECHANIC_ID, TODAY.minusDays(10));
        MaintenanceRecord othersRecent = record(2, OTHER_MECHANIC_ID, TODAY.minusDays(1));
        visitLocked(mineOld, othersRecent);
        when(partWriter.replaceUsage(anyLong(), anyLong(), anyLong(), anyString(), anyList(), any(PartUsageMode.class)))
            .thenReturn(List.of());

        service().replaceVisitParts(MECHANIC, VEHICLE, VISIT, parts());

        verify(partWriter).replaceUsage(eq(SHOP), eq(MECHANIC_ID), eq(VEHICLE), eq(VISIT), anyList(), eq(PartUsageMode.VISIT_EDIT));
    }

    @Test
    @DisplayName("84: 익명화한 고객 차량은 409 INVALID_STATUS_TRANSITION(K22) — 권한·재고를 보기 전에 막는다")
    void replace_anonymizedCustomerVehicle() {
        doThrow(new BusinessException(ErrorCode.INVALID_STATUS_TRANSITION)).when(vehicleWriter)
            .lockVehicleForRecordEdit(SHOP, VEHICLE);

        assertThat(thrown(() -> service().replaceVisitParts(OWNER, VEHICLE, VISIT, parts(usage(5, "1", "STOCK"))))
            .code()).isEqualTo(ErrorCode.INVALID_STATUS_TRANSITION);
        verify(repository, never()).findByShopIdAndVisitKeyOrderByIdAsc(anyLong(), anyString());
        verifyNoReplace();
    }

    @Test
    @DisplayName("84: 그 차량에 없는 방문은 404 — 차량 확인(잠금) 뒤 방문 행 잠금 읽기가 비어 있으면 part.api를 부르지 않는다")
    void replace_unknownVisitIs404() {
        visitLocked();

        assertThat(thrown(() -> service().replaceVisitParts(OWNER, VEHICLE, VISIT, parts())).code())
            .isEqualTo(ErrorCode.NOT_FOUND);
        verify(vehicleWriter).lockVehicleForRecordEdit(SHOP, VEHICLE);
        verifyNoReplace();
    }

    @Test
    @DisplayName("84: 다른 차량의 방문 키(같은 정비소)는 404 — 방문 기록이 이 차량 것이 아니면 막는다")
    void replace_visitOfAnotherVehicleIs404() {
        MaintenanceRecord anotherVehicle = MaintenanceRecord.record(SHOP, VEHICLE + 1, 1L, VISIT, TODAY, 50_000,
            RecordType.REPLACE, MECHANIC_ID, null, null);
        ReflectionTestUtils.setField(anotherVehicle, "id", 1L);
        ReflectionTestUtils.setField(anotherVehicle, "createdAt", TODAY.atTime(9, 0));
        visitLocked(anotherVehicle);

        assertThat(thrown(() -> service().replaceVisitParts(OWNER, VEHICLE, VISIT, parts())).code())
            .isEqualTo(ErrorCode.NOT_FOUND);
        verifyNoReplace();
    }

    @Test
    @DisplayName("84: 다른 정비소·없는 차량은 404(customer.api의 소유 확인과 잠금) — 방문 행도 읽지 않는다")
    void replace_otherShopVehicleIs404() {
        doThrow(new BusinessException(ErrorCode.NOT_FOUND)).when(vehicleWriter).lockVehicleForRecordEdit(SHOP, VEHICLE);

        assertThat(thrown(() -> service().replaceVisitParts(OWNER, VEHICLE, VISIT, parts())).code())
            .isEqualTo(ErrorCode.NOT_FOUND);
        verify(repository, never()).findByShopIdAndVisitKeyOrderByIdAsc(anyLong(), anyString());
        verifyNoReplace();
    }

    @Test
    @DisplayName("84: visitKey 형식 400 — 아무것도 조회하지 않는다")
    void replace_badVisitKey() {
        BusinessException e = thrown(() -> service().replaceVisitParts(OWNER, VEHICLE, "x", parts()));

        assertThat(e.code()).isEqualTo(ErrorCode.INVALID_INPUT);
        verifyNoInteractions(repository, vehicleWriter, partWriter);
    }

    @Test
    @DisplayName("84: parts[i] 형식 400(part.api requireUsageFormat)은 차량 404·익명화 409·방문 404·권한 403보다 먼저 — 차량·방문을 읽지 않는다(계약 4장)")
    void replace_partsFormatBeforeOwnership() {
        // 다른 정비소 차량(404)이어도 형식이 틀리면 400이 먼저다
        lenient().doThrow(new BusinessException(ErrorCode.NOT_FOUND)).when(vehicleWriter).lockVehicleForRecordEdit(SHOP, VEHICLE);
        doThrow(BusinessException.invalidField("parts[0].source", "출처를 골라 주세요.")).when(partWriter).requireUsageFormat(anyList());

        BusinessException e = thrown(() -> service().replaceVisitParts(MECHANIC, VEHICLE, VISIT, parts(usage(5, "1", "BAD"))));

        assertThat(e.code()).isEqualTo(ErrorCode.INVALID_INPUT);
        assertThat(e.fieldErrors()).extracting(f -> f.field()).containsExactly("parts[0].source");
        verifyNoInteractions(vehicleWriter, repository);
        verifyNoReplace();
    }

    @Test
    @DisplayName("84: 형식 검사는 요청 그대로의 입력으로 visitKey 형식 다음·차량 잠금 전에 한 번 부르고, 같은 입력으로 교체한다")
    void replace_formatCheckedFirstWithSameInputs() {
        visitLocked(record(1, MECHANIC_ID, TODAY));
        when(partWriter.replaceUsage(anyLong(), anyLong(), anyLong(), anyString(), anyList(), any(PartUsageMode.class)))
            .thenReturn(List.of());

        service().replaceVisitParts(OWNER, VEHICLE, VISIT, parts(usage(5, "3", "STOCK")));

        List<PartUsageInput> expected = List.of(new PartUsageInput(5L, new BigDecimal("3"), "STOCK"));
        var order = inOrder(partWriter, vehicleWriter, repository);
        order.verify(partWriter).requireUsageFormat(expected);
        order.verify(vehicleWriter).lockVehicleForRecordEdit(SHOP, VEHICLE);
        order.verify(repository).findByShopIdAndVisitKeyOrderByIdAsc(SHOP, VISIT);
        order.verify(partWriter).replaceUsage(SHOP, OWNER_ID, VEHICLE, VISIT, expected, PartUsageMode.VISIT_EDIT);
    }

    @Test
    @DisplayName("84: part.api가 던진 오류(재고 부족 409 등)는 그대로 올라간다 — 트랜잭션이 통째로 취소된다")
    void replace_partErrorPropagates() {
        MaintenanceRecord old = record(1, MECHANIC_ID, TODAY);
        visitLocked(old);
        when(partWriter.replaceUsage(anyLong(), anyLong(), anyLong(), anyString(), anyList(), any(PartUsageMode.class)))
            .thenThrow(new BusinessException(ErrorCode.INSUFFICIENT_STOCK));

        assertThat(thrown(() -> service().replaceVisitParts(OWNER, VEHICLE, VISIT, parts(usage(5, "99", "STOCK")))).code())
            .isEqualTo(ErrorCode.INSUFFICIENT_STOCK);
    }

    // ---------- API 12 parts ----------

    private void ownedVehicle() {
        when(vehicleWriter.getOwnedVehicleForVisit(SHOP, VEHICLE))
            .thenReturn(new VehicleRef(VEHICLE, 1L, "12가3456", "아반떼", 2019, 50_000));
        doAnswer(inv -> inv.getArgument(0)).when(repository).saveAll(any());
    }

    private static VisitSaveRequest saveRequest(List<UsageInput> partRows) {
        return new VisitSaveRequest(TODAY, 55_000, null, null,
            List.of(new RecordInput(1L, RecordType.REPLACE, null, null, null, null)), partRows);
    }

    @Test
    @DisplayName("12 parts: 기록 저장 뒤 같은 방문의 visitKey로 part.api를 부른다(VISIT_SAVE, 저장한 계정) — 같은 트랜잭션에서 STOCK분을 줄인다")
    void save_withParts_callsPartApiAfterRecords() {
        ownedVehicle();

        VisitSaveResponse res = service().saveVisit(SHOP, MECHANIC_ID, VEHICLE,
            saveRequest(List.of(usage(5, "2", "STOCK"), usage(9, "1", "EXTERNAL"))));

        var order = inOrder(repository, partWriter);
        order.verify(repository).saveAll(any());
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<PartUsageInput>> inputs = ArgumentCaptor.forClass(List.class);
        order.verify(partWriter).replaceUsage(eq(SHOP), eq(MECHANIC_ID), eq(VEHICLE), eq(res.visitKey()), inputs.capture(),
            eq(PartUsageMode.VISIT_SAVE));
        assertThat(inputs.getValue()).containsExactly(new PartUsageInput(5L, new BigDecimal("2"), "STOCK"),
            new PartUsageInput(9L, new BigDecimal("1"), "EXTERNAL"));
    }

    @Test
    @DisplayName("12 parts: 보내지 않거나 빈 목록이면 part.api를 부르지 않는다(기존 동작 그대로)")
    void save_withoutParts_doesNotTouchPartApi() {
        ownedVehicle();

        service().saveVisit(SHOP, MECHANIC_ID, VEHICLE, saveRequest(null));
        service().saveVisit(SHOP, MECHANIC_ID, VEHICLE, saveRequest(List.of()));

        verifyNoInteractions(partWriter);
    }

    @Test
    @DisplayName("12 parts: part.api가 재고 부족 409를 던지면 그대로 올라가 정비 기록 저장까지 취소된다(부분 저장 없음)")
    void save_partErrorPropagates() {
        ownedVehicle();
        when(partWriter.replaceUsage(anyLong(), anyLong(), anyLong(), anyString(), anyList(), any(PartUsageMode.class)))
            .thenThrow(new BusinessException(ErrorCode.INSUFFICIENT_STOCK));

        assertThat(thrown(() -> service().saveVisit(SHOP, MECHANIC_ID, VEHICLE, saveRequest(List.of(usage(5, "99", "STOCK")))))
            .code()).isEqualTo(ErrorCode.INSUFFICIENT_STOCK);
    }
}
