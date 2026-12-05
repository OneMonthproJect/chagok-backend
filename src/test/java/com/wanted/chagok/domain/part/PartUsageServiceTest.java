package com.wanted.chagok.domain.part;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.wanted.chagok.domain.part.api.PartUsageInput;
import com.wanted.chagok.domain.part.api.PartUsageMode;
import com.wanted.chagok.domain.part.api.PartUsageRef;
import com.wanted.chagok.domain.part.entity.MaintenancePartUsage;
import com.wanted.chagok.domain.part.entity.MovementType;
import com.wanted.chagok.domain.part.entity.Part;
import com.wanted.chagok.domain.part.entity.Part.PartInfo;
import com.wanted.chagok.domain.part.entity.PartCategory;
import com.wanted.chagok.domain.part.entity.PartUnit;
import com.wanted.chagok.domain.part.entity.StockMovement;
import com.wanted.chagok.domain.part.entity.UsageSource;
import com.wanted.chagok.domain.part.repository.MaintenancePartUsageRepository;
import com.wanted.chagok.domain.part.repository.PartRepository;
import com.wanted.chagok.domain.part.repository.StockMovementRepository;
import com.wanted.chagok.domain.part.service.PartUsageService;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.global.response.ApiResponse.FieldErrorDetail;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * P2-E4 2차: 방문에 쓴 부품을 정하고 STOCK분만 재고에 반영하는 규칙 (API 12 {@code parts}·84, chagok-docs#335 계약 3·4장, 확정값 1·4·7).
 * DB 없음 — 저장소는 가짜다. 행 잠금·실제 version 유지·동시 출고는 {@code PartUsageDbTest}가 본다.
 */
class PartUsageServiceTest {

    private static final long SHOP = 1L;
    private static final long STAFF = 7L;
    private static final long VEHICLE = 11L;
    private static final String VISIT = "00000000-0000-4000-8000-000000000001";
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 4, 10, 0);
    private static final LocalDateTime EARLIER = LocalDateTime.of(2026, 12, 1, 9, 0);

    private PartRepository partRepository;
    private StockMovementRepository movementRepository;
    private MaintenancePartUsageRepository usageRepository;
    private PartUsageService service;
    private final List<MaintenancePartUsage> existing = new ArrayList<>();
    private final List<Part> shopParts = new ArrayList<>();

    private static BigDecimal q(String value) {
        return new BigDecimal(value);
    }

    private static Part part(long id, PartUnit unit, String current) {
        Part p = Part.register(SHOP, new PartInfo("P-" + id, "부품" + id, PartCategory.ETC, null, null, q("1"), null, null), unit,
            q(current), EARLIER);
        ReflectionTestUtils.setField(p, "id", id);
        ReflectionTestUtils.setField(p, "lastUsedAt", EARLIER);
        return p;
    }

    private static PartUsageInput in(Long partId, String quantity, String source) {
        return new PartUsageInput(partId, quantity == null ? null : q(quantity), source);
    }

    private static MaintenancePartUsage used(long partId, String quantity, UsageSource source) {
        return MaintenancePartUsage.of(SHOP, VEHICLE, VISIT, partId, q(quantity), source);
    }

    @BeforeEach
    void setUp() {
        partRepository = mock(PartRepository.class);
        movementRepository = mock(StockMovementRepository.class);
        usageRepository = mock(MaintenancePartUsageRepository.class);
        service = new PartUsageService(partRepository, movementRepository, usageRepository,
            Clock.fixed(NOW.atZone(ZoneId.of("Asia/Seoul")).toInstant(), ZoneId.of("Asia/Seoul")));
        when(usageRepository.findByShopIdAndVisitKeyOrderByPartIdAsc(SHOP, VISIT)).thenAnswer(i -> List.copyOf(existing));
        when(partRepository.findByShopIdAndIdInOrderByIdAsc(eq(SHOP), anyCollection())).thenAnswer(i -> {
            Collection<Long> ids = i.getArgument(1);
            return shopParts.stream().filter(p -> ids.contains(p.getId())).sorted((a, b) -> Long.compare(a.getId(), b.getId())).toList();
        });
        when(movementRepository.save(any(StockMovement.class))).thenAnswer(i -> i.getArgument(0));
    }

    private List<StockMovement> savedMovements() {
        ArgumentCaptor<StockMovement> captor = ArgumentCaptor.forClass(StockMovement.class);
        verify(movementRepository, org.mockito.Mockito.atLeast(0)).save(captor.capture());
        return captor.getAllValues();
    }

    @Test
    @DisplayName("12 저장: STOCK 줄만 현재고를 줄이고 MAINTENANCE_OUT을 남긴다 — EXTERNAL·CUSTOMER는 기록만, version을 올리는 엔티티 변경 없이 벌크 갱신")
    void saveDeductsOnlyStock() {
        shopParts.add(part(5, PartUnit.EA, "10"));
        shopParts.add(part(3, PartUnit.L, "4.5"));
        shopParts.add(part(9, PartUnit.EA, "2"));

        List<PartUsageRef> result = service.replaceUsage(SHOP, STAFF, VEHICLE, VISIT,
            List.of(in(5L, "3", "STOCK"), in(3L, "1.25", "STOCK"), in(9L, "1", "EXTERNAL")), PartUsageMode.VISIT_SAVE);

        verify(partRepository).applyUsage(SHOP, 5L, q("7"), NOW, NOW);
        verify(partRepository).applyUsage(SHOP, 3L, q("3.25"), NOW, NOW);
        verify(partRepository, never()).applyUsage(eq(SHOP), eq(9L), any(), any(), any());
        List<StockMovement> moves = savedMovements();
        assertThat(moves).hasSize(2);
        assertThat(moves).extracting(StockMovement::getPartId).containsExactly(3L, 5L);
        assertThat(moves).extracting(StockMovement::getType).containsOnly(MovementType.MAINTENANCE_OUT);
        assertThat(moves.get(0).getDelta()).isEqualByComparingTo("-1.25");
        assertThat(moves.get(0).getBeforeQuantity()).isEqualByComparingTo("4.5");
        assertThat(moves.get(0).getAfterQuantity()).isEqualByComparingTo("3.25");
        assertThat(moves.get(1).getDelta()).isEqualByComparingTo("-3");
        assertThat(moves).allSatisfy(m -> {
            assertThat(m.getStaffId()).isEqualTo(STAFF);
            assertThat(m.getVehicleId()).isEqualTo(VEHICLE);
            assertThat(m.getVisitKey()).isEqualTo(VISIT);
        });
        ArgumentCaptor<MaintenancePartUsage> rows = ArgumentCaptor.forClass(MaintenancePartUsage.class);
        verify(usageRepository, org.mockito.Mockito.times(3)).save(rows.capture());
        assertThat(rows.getAllValues()).extracting(MaintenancePartUsage::getSource)
            .containsExactlyInAnyOrder(UsageSource.STOCK, UsageSource.STOCK, UsageSource.EXTERNAL);
        // 응답은 partId 오름차순, 수량은 짧은 숫자(확정값 7)
        assertThat(result).extracting(PartUsageRef::partId).containsExactly(3L, 5L, 9L);
        assertThat(result.get(0).quantity().toPlainString()).isEqualTo("1.25");
        assertThat(result.get(1).quantity().toPlainString()).isEqualTo("3");
        assertThat(result.get(1)).extracting(PartUsageRef::unit, PartUsageRef::partNo, PartUsageRef::source)
            .containsExactly("EA", "P-5", "STOCK");
    }

    @Test
    @DisplayName("부품 행은 partId 오름차순으로 잠가 읽는다 — 새 목록과 지금 목록의 부품을 합쳐서(교착 방지)")
    void locksUnionInAscendingOrder() {
        shopParts.add(part(8, PartUnit.EA, "10"));
        shopParts.add(part(2, PartUnit.EA, "10"));
        shopParts.add(part(5, PartUnit.EA, "10"));
        existing.add(used(5, "1", UsageSource.STOCK));

        service.replaceUsage(SHOP, STAFF, VEHICLE, VISIT, List.of(in(8L, "1", "STOCK"), in(2L, "1", "STOCK")),
            PartUsageMode.VISIT_EDIT);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Collection<Long>> ids = ArgumentCaptor.forClass(Collection.class);
        verify(partRepository).findByShopIdAndIdInOrderByIdAsc(eq(SHOP), ids.capture());
        assertThat(ids.getValue()).containsExactly(2L, 5L, 8L);
    }

    @Test
    @DisplayName("84 같은 목록을 두 번 보내면 두 번째는 차이가 0이라 이동·현재고 변화·사용 줄 변경이 없다(멱등)")
    void sameRequestTwiceIsIdempotent() {
        shopParts.add(part(5, PartUnit.EA, "7"));
        existing.add(used(5, "3", UsageSource.STOCK));
        existing.add(used(9, "1", UsageSource.EXTERNAL));
        shopParts.add(part(9, PartUnit.EA, "2"));

        service.replaceUsage(SHOP, STAFF, VEHICLE, VISIT, List.of(in(5L, "3", "STOCK"), in(9L, "1.00", "EXTERNAL")),
            PartUsageMode.VISIT_EDIT);

        verify(partRepository, never()).applyUsage(anyLong(), anyLong(), any(), any(), any());
        verify(movementRepository, never()).save(any());
        verify(usageRepository, never()).save(any());
        verify(usageRepository, never()).delete(any());
    }

    @Test
    @DisplayName("84 수량을 늘리면 늘린 만큼 쓰고(MAINTENANCE_CORRECTION, 음수 증감), 줄이면 되돌린다(양수 증감) — 마지막 사용 시각은 쓸 때만 바뀜")
    void correctionIncreaseAndDecrease() {
        Part up = part(5, PartUnit.EA, "10");
        Part down = part(6, PartUnit.EA, "10");
        shopParts.add(up);
        shopParts.add(down);
        existing.add(used(5, "2", UsageSource.STOCK));
        existing.add(used(6, "4", UsageSource.STOCK));

        service.replaceUsage(SHOP, STAFF, VEHICLE, VISIT, List.of(in(5L, "5", "STOCK"), in(6L, "1", "STOCK")),
            PartUsageMode.VISIT_EDIT);

        verify(partRepository).applyUsage(SHOP, 5L, q("7"), NOW, NOW);
        verify(partRepository).applyUsage(SHOP, 6L, q("13"), EARLIER, NOW); // 되돌림은 마지막 사용 시각을 그대로
        List<StockMovement> moves = savedMovements();
        assertThat(moves).extracting(StockMovement::getType).containsOnly(MovementType.MAINTENANCE_CORRECTION);
        assertThat(moves.get(0).getDelta()).isEqualByComparingTo("-3");
        assertThat(moves.get(1).getDelta()).isEqualByComparingTo("3");
        assertThat(existing.get(0).getQuantity()).isEqualByComparingTo("5"); // 같은 줄을 바꾼다(UNIQUE 때문에 지우고 넣지 않음)
        assertThat(existing.get(1).getQuantity()).isEqualByComparingTo("1");
        verify(usageRepository, never()).save(any());
    }

    @Test
    @DisplayName("84 STOCK → EXTERNAL로 바꾸면 재고로 돌아오고, EXTERNAL → STOCK이면 그만큼 쓴다")
    void sourceChangeMovesStock() {
        shopParts.add(part(5, PartUnit.EA, "10"));
        shopParts.add(part(6, PartUnit.EA, "10"));
        existing.add(used(5, "2", UsageSource.STOCK));
        existing.add(used(6, "3", UsageSource.EXTERNAL));

        service.replaceUsage(SHOP, STAFF, VEHICLE, VISIT, List.of(in(5L, "2", "EXTERNAL"), in(6L, "3", "STOCK")),
            PartUsageMode.VISIT_EDIT);

        verify(partRepository).applyUsage(SHOP, 5L, q("12"), EARLIER, NOW);
        verify(partRepository).applyUsage(SHOP, 6L, q("7"), NOW, NOW);
        assertThat(existing.get(0).getSource()).isEqualTo(UsageSource.EXTERNAL);
        assertThat(existing.get(1).getSource()).isEqualTo(UsageSource.STOCK);
    }

    @Test
    @DisplayName("84 빈 목록은 사용 부품을 모두 지우고 STOCK분만 재고로 되돌린다 — 지워지는 줄은 delete")
    void emptyListClearsAndRestores() {
        shopParts.add(part(5, PartUnit.EA, "10"));
        shopParts.add(part(6, PartUnit.EA, "10"));
        MaintenancePartUsage stock = used(5, "2", UsageSource.STOCK);
        MaintenancePartUsage external = used(6, "9", UsageSource.EXTERNAL);
        existing.add(stock);
        existing.add(external);

        List<PartUsageRef> result = service.replaceUsage(SHOP, STAFF, VEHICLE, VISIT, List.of(), PartUsageMode.VISIT_EDIT);

        assertThat(result).isEmpty();
        verify(partRepository).applyUsage(SHOP, 5L, q("12"), EARLIER, NOW);
        verify(partRepository, never()).applyUsage(eq(SHOP), eq(6L), any(), any(), any());
        verify(usageRepository).delete(stock);
        verify(usageRepository).delete(external);
        assertThat(savedMovements()).hasSize(1);
    }

    @Test
    @DisplayName("사용 목록도 없고 지금 목록도 없으면 아무것도 읽거나 쓰지 않는다")
    void nothingToDo() {
        assertThat(service.replaceUsage(SHOP, STAFF, VEHICLE, VISIT, List.of(), PartUsageMode.VISIT_SAVE)).isEmpty();
        assertThat(service.replaceUsage(SHOP, STAFF, VEHICLE, VISIT, null, PartUsageMode.VISIT_SAVE)).isEmpty();
        verify(partRepository, never()).findByShopIdAndIdInOrderByIdAsc(anyLong(), anyCollection());
    }

    @Test
    @DisplayName("재고 부족: 현재고보다 많이 쓰면 409 INSUFFICIENT_STOCK + details {partId, available}, 현재고·이동은 바뀌지 않음(확정값 1)")
    void insufficientStock() {
        shopParts.add(part(5, PartUnit.EA, "2"));

        assertThatThrownBy(() -> service.replaceUsage(SHOP, STAFF, VEHICLE, VISIT, List.of(in(5L, "3", "STOCK")),
            PartUsageMode.VISIT_SAVE))
            .isInstanceOfSatisfying(BusinessException.class, e -> {
                assertThat(e.code()).isEqualTo(ErrorCode.INSUFFICIENT_STOCK);
                Map<?, ?> details = (Map<?, ?>) e.details();
                assertThat(details.get("partId")).isEqualTo(5L);
                assertThat(((BigDecimal) details.get("available")).toPlainString()).isEqualTo("2");
            });
        verify(partRepository, never()).applyUsage(anyLong(), anyLong(), any(), any(), any());
        verify(movementRepository, never()).save(any());
    }

    @Test
    @DisplayName("재고가 정확히 0이 되는 사용은 허용한다(음수만 막음)")
    void usingAllStockIsAllowed() {
        shopParts.add(part(5, PartUnit.EA, "3"));

        service.replaceUsage(SHOP, STAFF, VEHICLE, VISIT, List.of(in(5L, "3", "STOCK")), PartUsageMode.VISIT_SAVE);

        verify(partRepository).applyUsage(SHOP, 5L, q("0"), NOW, NOW);
    }

    @Test
    @DisplayName("되돌려서 현재고가 99,999.99를 넘으면 400 INVALID_INPUT")
    void restoreOverMaxIsRejected() {
        shopParts.add(part(5, PartUnit.EA, "99999"));
        existing.add(used(5, "5", UsageSource.STOCK));

        assertThatThrownBy(() -> service.replaceUsage(SHOP, STAFF, VEHICLE, VISIT, List.of(), PartUsageMode.VISIT_EDIT))
            .isInstanceOfSatisfying(BusinessException.class, e -> {
                assertThat(e.code()).isEqualTo(ErrorCode.INVALID_INPUT);
                assertThat(e.fieldErrors()).extracting(FieldErrorDetail::field).containsExactly("parts");
            });
    }

    @Test
    @DisplayName("없는 부품·다른 정비소 부품은 같은 404 — 재고도 이동도 바뀌지 않음(X)")
    void unknownOrOtherShopPartIs404() {
        shopParts.add(part(5, PartUnit.EA, "10"));

        assertThatThrownBy(() -> service.replaceUsage(SHOP, STAFF, VEHICLE, VISIT,
            List.of(in(5L, "1", "STOCK"), in(404L, "1", "STOCK")), PartUsageMode.VISIT_SAVE))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.NOT_FOUND));
        verify(partRepository, never()).applyUsage(anyLong(), anyLong(), any(), any(), any());
    }

    @Test
    @DisplayName("형식 400: 출처 값·수량(0·음수·소수 셋째 자리)·같은 partId 중복·필수 칸을 모아서 알린다 — 소유 확인(404)보다 먼저")
    void formatErrorsAreCollected() {
        assertThatThrownBy(() -> service.replaceUsage(SHOP, STAFF, VEHICLE, VISIT,
            List.of(in(5L, "0", "STOCK"), in(5L, "1", "UNKNOWN"), in(6L, "1.234", "STOCK"), in(null, null, "STOCK")),
            PartUsageMode.VISIT_SAVE))
            .isInstanceOfSatisfying(BusinessException.class, e -> {
                assertThat(e.code()).isEqualTo(ErrorCode.INVALID_INPUT);
                assertThat(e.fieldErrors()).extracting(FieldErrorDetail::field).containsExactly(
                    "parts[0].quantity", "parts[1].partId", "parts[1].source", "parts[2].quantity", "parts[3].partId",
                    "parts[3].quantity");
            });
        verify(partRepository, never()).findByShopIdAndIdInOrderByIdAsc(anyLong(), anyCollection());
    }

    @Test
    @DisplayName("requireUsageFormat: replaceUsage의 첫 형식 검사와 같은 400·칸을 DB를 읽지 않고 낸다(84가 404·403보다 먼저 부름). 맞으면 통과")
    void requireUsageFormatChecksWithoutReading() {
        assertThatThrownBy(() -> service.requireUsageFormat(
            List.of(in(5L, "0", "STOCK"), in(5L, "1", "UNKNOWN"), in(6L, "1.234", "STOCK"), in(null, null, "STOCK"))))
            .isInstanceOfSatisfying(BusinessException.class, e -> {
                assertThat(e.code()).isEqualTo(ErrorCode.INVALID_INPUT);
                assertThat(e.fieldErrors()).extracting(FieldErrorDetail::field).containsExactly(
                    "parts[0].quantity", "parts[1].partId", "parts[1].source", "parts[2].quantity", "parts[3].partId",
                    "parts[3].quantity");
            });

        service.requireUsageFormat(List.of(in(5L, "1.5", "STOCK"), in(6L, "2", "EXTERNAL")));
        service.requireUsageFormat(List.of());
        verifyNoInteractions(partRepository, movementRepository, usageRepository);
    }

    @Test
    @DisplayName("단위 검사: EA 부품의 수량은 정수만(400 parts[i].quantity), L 부품은 소수 둘째 자리까지 통과")
    void eaMustBeInteger() {
        shopParts.add(part(5, PartUnit.EA, "10"));
        shopParts.add(part(6, PartUnit.L, "10"));

        assertThatThrownBy(() -> service.replaceUsage(SHOP, STAFF, VEHICLE, VISIT,
            List.of(in(6L, "1.5", "STOCK"), in(5L, "1.5", "STOCK")), PartUsageMode.VISIT_SAVE))
            .isInstanceOfSatisfying(BusinessException.class, e -> {
                assertThat(e.code()).isEqualTo(ErrorCode.INVALID_INPUT);
                assertThat(e.fieldErrors()).extracting(FieldErrorDetail::field).containsExactly("parts[1].quantity");
            });
        verify(partRepository, never()).applyUsage(anyLong(), anyLong(), any(), any(), any());
    }

    @Test
    @DisplayName("사용 안 함 부품: 새 줄·수량·출처가 바뀐 줄은 400 parts[i].partId, 그대로 두거나 줄을 지우는 것은 통과(남은 기록은 그대로)")
    void inactivePartRules() {
        Part inactive = part(5, PartUnit.EA, "10");
        inactive.changeActive(false);
        shopParts.add(inactive);
        existing.add(used(5, "2", UsageSource.STOCK));

        // 남은 줄의 수량·출처를 바꾸는 것은 새로 쓰는 것이라 막는다
        assertThatThrownBy(() -> service.replaceUsage(SHOP, STAFF, VEHICLE, VISIT, List.of(in(5L, "3", "STOCK")),
            PartUsageMode.VISIT_EDIT))
            .isInstanceOfSatisfying(BusinessException.class, e -> {
                assertThat(e.code()).isEqualTo(ErrorCode.INVALID_INPUT);
                assertThat(e.fieldErrors()).extracting(FieldErrorDetail::field).containsExactly("parts[0].partId");
            });
        assertThatThrownBy(() -> service.replaceUsage(SHOP, STAFF, VEHICLE, VISIT, List.of(in(5L, "2", "EXTERNAL")),
            PartUsageMode.VISIT_EDIT)).isInstanceOf(BusinessException.class);
        verify(partRepository, never()).applyUsage(anyLong(), anyLong(), any(), any(), any());

        // 그대로 두면 통과(차이 0)
        service.replaceUsage(SHOP, STAFF, VEHICLE, VISIT, List.of(in(5L, "2", "STOCK")), PartUsageMode.VISIT_EDIT);
        verify(partRepository, never()).applyUsage(anyLong(), anyLong(), any(), any(), any());

        // 줄을 지우면 통과하고 STOCK분이 돌아온다
        service.replaceUsage(SHOP, STAFF, VEHICLE, VISIT, List.of(), PartUsageMode.VISIT_EDIT);
        verify(partRepository).applyUsage(SHOP, 5L, q("12"), EARLIER, NOW);
    }

    @Test
    @DisplayName("사용 안 함 부품을 처음 쓰면(새 줄) 400 — EXTERNAL이어도 새로 사용하는 것이라 막는다")
    void newUseOfInactiveIsRejected() {
        Part inactive = part(5, PartUnit.EA, "10");
        inactive.changeActive(false);
        shopParts.add(inactive);

        assertThatThrownBy(() -> service.replaceUsage(SHOP, STAFF, VEHICLE, VISIT, List.of(in(5L, "1", "EXTERNAL")),
            PartUsageMode.VISIT_SAVE))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_INPUT));
    }

    @Test
    @DisplayName("83 조회: 사용 줄에 품번·이름·단위를 붙여 partId 오름차순으로 돌려주고, 없으면 빈 목록")
    void findUsage() {
        Part p = part(5, PartUnit.L, "10");
        p.changeActive(false); // 사용 안 함 부품도 남은 기록이라 조회에 나온다
        when(partRepository.findByShopIdAndIdIn(eq(SHOP), anyCollection())).thenReturn(List.of(p));
        existing.add(used(5, "1.50", UsageSource.CUSTOMER));

        List<PartUsageRef> refs = service.findUsage(SHOP, VISIT);

        assertThat(refs).hasSize(1);
        assertThat(refs.get(0)).extracting(PartUsageRef::partId, PartUsageRef::partNo, PartUsageRef::name, PartUsageRef::unit,
            PartUsageRef::source).containsExactly(5L, "P-5", "부품5", "L", "CUSTOMER");
        assertThat(refs.get(0).quantity().toPlainString()).isEqualTo("1.5");

        existing.clear();
        assertThat(service.findUsage(SHOP, VISIT)).isEmpty();
    }
}
