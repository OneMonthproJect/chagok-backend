package com.wanted.chagok.screen.businesshours.dto;

import com.wanted.chagok.domain.shop.api.BusinessHoursView;
import com.wanted.chagok.domain.shop.api.ClosureView;
import com.wanted.chagok.domain.shop.api.WeekdayHoursView;
import java.time.LocalDate;
import java.util.List;

/** API 70 응답: 69와 같은 {@code BusinessHours}에 걸린 예약(최대 50건)과 전체 수를 붙인다 (P2-E1 계약 1장). */
public record BusinessHoursSaveResponse(boolean configured, List<WeekdayHoursView> weekdays, List<ClosureView> closures, int version,
                                        LocalDate effectiveFrom, List<HoursConflict> conflicts, int conflictCount) {

    public static BusinessHoursSaveResponse of(BusinessHoursView hours, ConflictList conflicts) {
        return new BusinessHoursSaveResponse(hours.configured(), hours.weekdays(), hours.closures(), hours.version(),
            hours.effectiveFrom(), conflicts.items(), conflicts.count());
    }
}
