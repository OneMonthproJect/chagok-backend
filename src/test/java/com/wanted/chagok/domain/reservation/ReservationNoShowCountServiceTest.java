package com.wanted.chagok.domain.reservation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.wanted.chagok.domain.account.api.StaffReader;
import com.wanted.chagok.domain.customer.api.CustomerReader;
import com.wanted.chagok.domain.customer.api.CustomerWriter;
import com.wanted.chagok.domain.item.api.ItemReader;
import com.wanted.chagok.domain.reservation.entity.ReservationStatus;
import com.wanted.chagok.domain.reservation.repository.ReservationItemRepository;
import com.wanted.chagok.domain.reservation.repository.ReservationRepository;
import com.wanted.chagok.domain.reservation.repository.ReservationRevisionRepository;
import com.wanted.chagok.domain.reservation.service.ReservationService;
import com.wanted.chagok.global.config.ClockConfig;
import com.wanted.chagok.domain.reservation.api.BusinessHoursForBooking;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * P2-B2a 노쇼 횟수 {@code ReservationReader.countRecentNoShows} (08 07·17의 {@code noShowCount}). 기준일 계산을 확인한다:
 * 서버 {@code Clock}(서울) 오늘에서 달력으로 12개월을 뺀 날짜의 00:00부터 센다. 실제 쿼리는 {@code ReservationNoShowCountDbTest}.
 */
@ExtendWith(MockitoExtension.class)
class ReservationNoShowCountServiceTest {

    private static final long SHOP = 3L;
    private static final List<Long> VEHICLES = List.of(4L, 5L);

    @Mock
    private ReservationRepository repository;
    @Mock
    private ReservationItemRepository itemRepository;
    @Mock
    private ReservationRevisionRepository revisionRepository;
    @Mock
    private CustomerReader customerReader;
    @Mock
    private CustomerWriter customerWriter;
    @Mock
    private ItemReader itemReader;
    @Mock
    private StaffReader staffReader;

    private ReservationService service(String instant) {
        Clock clock = Clock.fixed(Instant.parse(instant), ClockConfig.SEOUL);
        return new ReservationService(repository, itemRepository, revisionRepository, customerReader, customerWriter,
            itemReader, staffReader, mock(BusinessHoursForBooking.class), null, clock);
    }

    @Test
    @DisplayName("기준일은 서울 오늘 − 12개월의 00:00이고, NO_SHOW만 그 차량 묶음·토큰의 정비소로 한 번 센다")
    void countsFromTwelveMonthsAgoStartOfDay() {
        // 2026-11-24 15:00 (Asia/Seoul)
        when(repository.countByShopIdAndVehicleIdInAndStatusAndReservedAtGreaterThanEqual(
            SHOP, VEHICLES, ReservationStatus.NO_SHOW, LocalDateTime.of(2025, 11, 24, 0, 0))).thenReturn(3L);

        assertThat(service("2026-11-24T06:00:00Z").countRecentNoShows(SHOP, VEHICLES)).isEqualTo(3);

        verify(repository).countByShopIdAndVehicleIdInAndStatusAndReservedAtGreaterThanEqual(
            SHOP, VEHICLES, ReservationStatus.NO_SHOW, LocalDateTime.of(2025, 11, 24, 0, 0));
    }

    @Test
    @DisplayName("서울 날짜로 계산한다: UTC로는 어제여도 서울이 오늘이면 서울 오늘 기준")
    void usesSeoulDate() {
        // 2026-11-23 16:00 UTC = 2026-11-24 01:00 Asia/Seoul
        when(repository.countByShopIdAndVehicleIdInAndStatusAndReservedAtGreaterThanEqual(
            SHOP, VEHICLES, ReservationStatus.NO_SHOW, LocalDateTime.of(2025, 11, 24, 0, 0))).thenReturn(1L);

        assertThat(service("2026-11-23T16:00:00Z").countRecentNoShows(SHOP, VEHICLES)).isEqualTo(1);
    }

    @Test
    @DisplayName("말일이 없는 달: 2028-02-29에서 12개월 전은 2027-02-28 (LocalDate.minusMonths)")
    void leapDayClampsToLastDayOfMonth() {
        // 2028-02-29 12:00 (Asia/Seoul)
        when(repository.countByShopIdAndVehicleIdInAndStatusAndReservedAtGreaterThanEqual(
            SHOP, VEHICLES, ReservationStatus.NO_SHOW, LocalDateTime.of(2027, 2, 28, 0, 0))).thenReturn(2L);

        assertThat(service("2028-02-29T03:00:00Z").countRecentNoShows(SHOP, VEHICLES)).isEqualTo(2);
    }

    @Test
    @DisplayName("차량이 없으면 DB를 묻지 않고 0")
    void emptyVehiclesIsZeroWithoutQuery() {
        assertThat(service("2026-11-24T06:00:00Z").countRecentNoShows(SHOP, List.of())).isZero();

        verifyNoInteractions(repository);
    }
}
