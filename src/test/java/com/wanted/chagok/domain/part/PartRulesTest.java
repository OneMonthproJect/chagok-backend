package com.wanted.chagok.domain.part;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.wanted.chagok.domain.part.entity.MovementType;
import com.wanted.chagok.domain.part.entity.Part;
import com.wanted.chagok.domain.part.entity.Part.PartInfo;
import com.wanted.chagok.domain.part.entity.PartCategory;
import com.wanted.chagok.domain.part.entity.PartUnit;
import com.wanted.chagok.domain.part.entity.Quantity;
import com.wanted.chagok.domain.part.entity.StockStatus;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * P2-E4 재고 규칙 (chagok-docs#335 계약 2~4장, 확정값 1·5·6·7, 빈칸 확정 9·10). DB 없음.
 * 수량 형식·재고 상태 경계·입출고 반영(사용 안 함·재고 부족·상한·마지막 입고 시각)·사용 안 함 전이를 본다.
 */
class PartRulesTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 4, 10, 0);
    private static final LocalDateTime EARLIER = LocalDateTime.of(2026, 12, 1, 9, 0);

    private static BigDecimal q(String value) {
        return new BigDecimal(value);
    }

    private static Part part(PartUnit unit, String current, String safety) {
        return Part.register(1L, new PartInfo("P-1", "부품", PartCategory.ETC, null, null, q(safety), null, null), unit,
            q(current), EARLIER);
    }

    @Test
    @DisplayName("수량 형식: EA는 정수만, L은 소수 둘째 자리까지, 0 ~ 99,999.99, 양수 요구 시 0은 오류")
    void quantityFormat() {
        assertThat(Quantity.error(q("3"), PartUnit.EA, false)).isNull();
        assertThat(Quantity.error(q("3.00"), PartUnit.EA, false)).isNull();
        assertThat(Quantity.error(q("1.5"), PartUnit.EA, false)).isEqualTo(Quantity.EA_FORMAT);
        assertThat(Quantity.error(q("-1"), PartUnit.EA, false)).isEqualTo(Quantity.EA_FORMAT);
        assertThat(Quantity.error(q("2.25"), PartUnit.L, false)).isNull();
        assertThat(Quantity.error(q("2.255"), PartUnit.L, false)).isEqualTo(Quantity.L_FORMAT);
        assertThat(Quantity.error(q("99999.99"), PartUnit.L, false)).isNull();
        assertThat(Quantity.error(q("100000"), PartUnit.L, false)).isEqualTo(Quantity.TOO_MANY);
        assertThat(Quantity.error(q("0"), PartUnit.EA, false)).isNull();
        assertThat(Quantity.error(q("0"), PartUnit.EA, true)).isEqualTo(Quantity.POSITIVE);
        assertThat(Quantity.error(null, PartUnit.EA, false)).isEqualTo(Quantity.REQUIRED);
    }

    @Test
    @DisplayName("응답 수량은 숫자 그대로 짧게: 12.00 → 12, 3.50 → 3.5, 120.00 → 120 (확정값 7)")
    void plainQuantity() {
        assertThat(Quantity.plain(q("12.00")).toPlainString()).isEqualTo("12");
        assertThat(Quantity.plain(q("3.50")).toPlainString()).isEqualTo("3.5");
        assertThat(Quantity.plain(q("120.00")).toString()).isEqualTo("120");
        assertThat(Quantity.plain(q("0.00")).toString()).isEqualTo("0");
    }

    @Test
    @DisplayName("재고 상태: OUT = 0, LOW = 0 < 현재고 ≤ 안전재고(안전재고 0이면 없음), OK = 그 밖")
    void stockStatus() {
        assertThat(StockStatus.of(q("0"), q("5"))).isEqualTo(StockStatus.OUT);
        assertThat(StockStatus.of(q("0"), q("0"))).isEqualTo(StockStatus.OUT);
        assertThat(StockStatus.of(q("5"), q("5"))).isEqualTo(StockStatus.LOW);
        assertThat(StockStatus.of(q("0.5"), q("5"))).isEqualTo(StockStatus.LOW);
        assertThat(StockStatus.of(q("5.01"), q("5"))).isEqualTo(StockStatus.OK);
        assertThat(StockStatus.of(q("1"), q("0"))).isEqualTo(StockStatus.OK);
    }

    @Test
    @DisplayName("입고는 늘리고 마지막 입고 시각을 바꾼다. 실사 조정은 센 수량으로 맞추고 입고 시각은 그대로(빈칸 확정 10)")
    void moveInAndStocktake() {
        Part p = part(PartUnit.EA, "2", "4");
        assertThat(p.getLastInAt()).isEqualTo(EARLIER);
        assertThat(p.move(MovementType.PURCHASE_IN, q("5"), NOW)).isEqualByComparingTo("2");
        assertThat(p.getCurrentQuantity()).isEqualByComparingTo("7");
        assertThat(p.getLastInAt()).isEqualTo(NOW);
        assertThat(p.stockStatus()).isEqualTo(StockStatus.OK);

        LocalDateTime later = NOW.plusHours(1);
        assertThat(p.move(MovementType.STOCKTAKE, q("10"), later)).isEqualByComparingTo("7");
        assertThat(p.getCurrentQuantity()).isEqualByComparingTo("10");
        assertThat(p.getLastInAt()).isEqualTo(NOW);
    }

    @Test
    @DisplayName("현재고보다 많이 빼면 409 INSUFFICIENT_STOCK + details { partId, available }, 현재고는 그대로 (확정값 1)")
    void insufficientStock() {
        Part p = part(PartUnit.L, "1.5", "2");
        assertThatThrownBy(() -> p.move(MovementType.DISPOSE, q("2"), NOW))
            .isInstanceOfSatisfying(BusinessException.class, e -> {
                assertThat(e.code()).isEqualTo(ErrorCode.INSUFFICIENT_STOCK);
                Map<?, ?> details = (Map<?, ?>) e.details();
                assertThat(details.get("available")).isEqualTo(q("1.5"));
                assertThat(details.keySet()).extracting(String::valueOf).containsExactly("partId", "available");
            });
        assertThat(p.getCurrentQuantity()).isEqualByComparingTo("1.5");
        // 딱 0까지는 된다
        p.move(MovementType.SUPPLIER_RETURN, q("1.5"), NOW);
        assertThat(p.stockStatus()).isEqualTo(StockStatus.OUT);
    }

    @Test
    @DisplayName("입고 뒤 99,999.99를 넘으면 400 quantity (확정값 6)")
    void overMax() {
        Part p = part(PartUnit.EA, "99999", "0");
        assertThatThrownBy(() -> p.move(MovementType.PURCHASE_IN, q("1"), NOW))
            .isInstanceOfSatisfying(BusinessException.class, e -> {
                assertThat(e.code()).isEqualTo(ErrorCode.INVALID_INPUT);
                assertThat(e.fieldErrors()).extracting(f -> f.field()).containsExactly("quantity");
            });
        assertThat(p.getCurrentQuantity()).isEqualByComparingTo("99999");
    }

    @Test
    @DisplayName("사용 안 함 부품은 들이는 유형만 409, 줄이는 쪽·실사 조정은 된다 (확정값 5). 같은 상태로 다시 바꾸면 409 (빈칸 확정 9)")
    void inactiveRules() {
        Part p = part(PartUnit.EA, "5", "0");
        p.changeActive(false);
        assertThatThrownBy(() -> p.changeActive(false))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_STATUS_TRANSITION));
        for (MovementType in : new MovementType[] {MovementType.PURCHASE_IN, MovementType.RETURN_IN}) {
            assertThatThrownBy(() -> p.move(in, q("1"), NOW))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_STATUS_TRANSITION));
        }
        p.move(MovementType.DISPOSE, q("1"), NOW);
        p.move(MovementType.STOCKTAKE, q("2"), NOW);
        assertThat(p.getCurrentQuantity()).isEqualByComparingTo("2");
        p.changeActive(true);
        p.move(MovementType.PURCHASE_IN, q("1"), NOW);
        assertThat(p.getCurrentQuantity()).isEqualByComparingTo("3");
    }

    @Test
    @DisplayName("81에서 쓸 수 있는 유형은 5개뿐 — 최초 재고·정비 사용은 목록 밖(null)")
    void manualTypes() {
        assertThat(MovementType.parseManual("PURCHASE_IN")).isEqualTo(MovementType.PURCHASE_IN);
        assertThat(MovementType.parseManual("INITIAL")).isNull();
        assertThat(MovementType.parseManual("MAINTENANCE_OUT")).isNull();
        assertThat(MovementType.parseManual("purchase_in")).isNull();
        assertThat(PartCategory.parse("OIL")).isEqualTo(PartCategory.OIL);
        assertThat(PartCategory.parse("오일")).isNull();
        assertThat(PartUnit.parse("ml")).isNull();
    }

    @Test
    @DisplayName("최초 재고 0이면 마지막 입고 시각이 없다")
    void initialZero() {
        assertThat(part(PartUnit.EA, "0", "1").getLastInAt()).isNull();
    }
}
