package com.wanted.chagok.screen.booking.service;

import com.wanted.chagok.domain.reservation.api.BusinessHoursForBooking;
import com.wanted.chagok.domain.shop.api.ShopReader;
import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * 예약 16·19의 운영시간 확인 (P2-E1). reservation이 shop에 의존하지 않도록 두 api를 여기서 잇는다(CONVENTIONS 3장, 사용자 결정 2026-12-04).
 * 판정은 shop.api 한 곳({@code BusinessCalendar.conflictAt}) — 70·71의 걸린 예약과 같은 기준이다.
 */
@Component
public class BusinessHoursForBookingAdapter implements BusinessHoursForBooking {

    private final ShopReader shopReader;

    public BusinessHoursForBookingAdapter(ShopReader shopReader) {
        this.shopReader = shopReader;
    }

    @Override
    public Optional<String> findConflict(long shopId, LocalDateTime at) {
        return shopReader.findHoursConflict(shopId, at).map(Enum::name);
    }

    @Override
    public void lockForBooking(long shopId) {
        shopReader.lockHoursForBooking(shopId);
    }
}
