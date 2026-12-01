package com.wanted.chagok.domain.item;

import static org.assertj.core.api.Assertions.assertThat;

import com.wanted.chagok.domain.item.entity.ServiceItem;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 새 정비소의 기본 기준표 6행이 07 3.6 「기본 기준표 (D-01)」와 같다. DB 없음. */
class DefaultItemSetTest {

    @Test
    @DisplayName("코드·이름·개월·km·순서가 07 표와 같고 모두 쓰는 상태이며 그 정비소 것이다")
    void matches07() {
        List<ServiceItem> items = ServiceItem.defaultSet(9L);

        assertThat(items).hasSize(6);
        assertThat(items).extracting(ServiceItem::getCode)
            .containsExactly("ENGINE_OIL", "AIR_CLEANER", "AC_FILTER", "BRAKE_PAD", "TIRE", "BATTERY");
        assertThat(items).extracting(ServiceItem::getName)
            .containsExactly("엔진오일", "에어클리너", "에어컨필터", "브레이크패드", "타이어 상태 점검", "배터리");
        assertThat(items).extracting(ServiceItem::getCycleMonths).containsExactly((short) 6, (short) 12, (short) 6, (short) 12, (short) 6, (short) 36);
        assertThat(items).extracting(ServiceItem::getCycleKm).containsExactly(10000, 15000, 10000, 20000, 10000, 60000);
        assertThat(items).extracting(ServiceItem::getSortOrder).containsExactly((short) 1, (short) 2, (short) 3, (short) 4, (short) 5, (short) 6);
        assertThat(items).allSatisfy(item -> {
            assertThat(item.isActive()).isTrue();
            assertThat(item.getShopId()).isEqualTo(9L);
        });
    }
}
