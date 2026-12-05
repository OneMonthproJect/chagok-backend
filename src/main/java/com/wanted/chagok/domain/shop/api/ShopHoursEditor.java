package com.wanted.chagok.domain.shop.api;

import java.time.LocalDate;
import java.util.List;

/**
 * shop이 {@code screen}에 주는 운영시간 쓰기 계약 (P2-E1 API 70·71). 저장 뒤 걸리는 예약 안내는 예약·차량·직원을 함께 읽어야 해서
 * 호출하는 쪽({@code screen/businesshours})이 이 계약으로 저장한 다음 {@link ShopReader#findCalendar}로 판정한다. 구현은 {@code ShopHoursService}.
 * 둘 다 정비소 행을 잠근 뒤 처리하고, 호출한 쪽 트랜잭션에 합류한다.
 */
public interface ShopHoursEditor {

    /**
     * API 70: 확인 순서 400(칸별 {@code weekdays[i].openTime} 등) → 409 {@code CONCURRENT_MODIFICATION}(version 다름) → 저장.
     * 바뀐 요일마다 변경 이력을 남기고, 필수정보가 모두 찼으면 완료 시각을 남긴다.
     *
     * @param shopId  토큰의 정비소
     * @param staffId 토큰의 직원(이력의 actor)
     */
    BusinessHoursView saveHours(long shopId, long staffId, List<WeekdayHoursInput> weekdays, Integer version);

    /** API 71: 400(오늘 이전·사유 50자 초과) → 409 {@code CONFLICT}(같은 날짜 있음) → 저장·이력. 사유는 앞뒤 공백을 빼고, 비면 null. */
    ClosureView addClosure(long shopId, long staffId, LocalDate date, String reason);
}
