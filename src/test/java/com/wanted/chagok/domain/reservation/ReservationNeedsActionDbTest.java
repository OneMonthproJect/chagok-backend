package com.wanted.chagok.domain.reservation;

import static org.assertj.core.api.Assertions.assertThat;

import com.wanted.chagok.domain.reservation.entity.Reservation;
import com.wanted.chagok.domain.reservation.repository.ReservationRepository;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * 「처리 필요」 판정이 두 곳에서 같은지 실제 MySQL로 고정한다 (D-23, 08 15 {@code needsAction}, API 57 처리 필요 예약).
 * {@link ReservationRepository#findNeedsAction}(JPQL {@code reservedAt < :now})은 {@link Reservation#needsAction}
 * ({@code reservedAt.isBefore(now)})의 조건을 옮겨 적은 것이라, 경계(예약 시각 = 지금)에서 어긋나도 엔티티 시험만으로는 잡지 못한다
 * (chagok-backend#205 PM 리뷰 3). 빈 MySQL이 필요하다({@code ./gradlew dbTest}). 테스트 트랜잭션은 롤백한다.
 */
@Tag("db")
@SpringBootTest
@Transactional
class ReservationNeedsActionDbTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 3, 10, 0, 0);

    @Autowired
    private ReservationRepository reservationRepository;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    @DisplayName("처리 필요 쿼리 경계: 예약 시각이 지금과 같으면 제외, 지금보다 이전(1초라도)이면 포함, RESERVED 아닌 상태·다른 정비소 제외 — 엔티티 needsAction과 같다")
    void boundaryMatchesEntityRule() {
        // 예약 시각은 CHECK ck_reservation_reserved_at(V1에서 만들어 V4까지 그대로, 09 30분 칸) 때문에 정각·30분·0초만 넣을 수 있다
        // → 행은 그 시각으로 넣고, 경계는 now를 1초 움직여 확인한다
        long shop = insert("INSERT INTO shop (name, phone, status, created_at) VALUES ('경계정비소', '02-900-0581', 'ACTIVE', NOW())");
        long staff = insert("INSERT INTO staff (shop_id, login_id, password_hash, name, role, created_at) VALUES (" + shop
            + ", 'needs-boundary', 'x', '박사장', 'OWNER', NOW())");
        long customer = insert("INSERT INTO customer (shop_id, name, phone, consent, created_at, updated_at) VALUES (" + shop
            + ", '고객', '010-9000-0581', TRUE, NOW(), NOW())");
        long vehicle = insert("INSERT INTO vehicle (shop_id, customer_id, plate_number, model, created_at, updated_at) VALUES (" + shop
            + ", " + customer + ", 'nb-1', '아반떼', NOW(), NOW())");

        long earlier = reservation(shop, staff, vehicle, NOW.minusMinutes(30), "RESERVED");
        long atNow = reservation(shop, staff, vehicle, NOW, "RESERVED");
        reservation(shop, staff, vehicle, NOW.plusMinutes(30), "RESERVED");
        reservation(shop, staff, vehicle, NOW.minusHours(1), "CANCELED");
        reservation(shop, staff, vehicle, NOW.minusHours(2), "COMPLETED");
        // 다른 정비소의 더 이른 RESERVED — shopId 조건으로 빠져야 한다(격리, dyk816 리뷰)
        long otherShop = insert("INSERT INTO shop (name, phone, status, created_at) VALUES ('경계다른정비소', '02-900-0582', 'ACTIVE', NOW())");
        long otherStaff = insert("INSERT INTO staff (shop_id, login_id, password_hash, name, role, created_at) VALUES (" + otherShop
            + ", 'needs-boundary-b', 'x', '박사장', 'OWNER', NOW())");
        long otherCustomer = insert("INSERT INTO customer (shop_id, name, phone, consent, created_at, updated_at) VALUES (" + otherShop
            + ", '고객', '010-9000-0582', TRUE, NOW(), NOW())");
        long otherVehicle = insert("INSERT INTO vehicle (shop_id, customer_id, plate_number, model, created_at, updated_at) VALUES ("
            + otherShop + ", " + otherCustomer + ", 'nb-2', '아반떼', NOW(), NOW())");
        long otherEarlier = reservation(otherShop, otherStaff, otherVehicle, NOW.minusHours(3), "RESERVED");
        assertThat(reservationRepository.findNeedsAction(otherShop, NOW)).extracting(Reservation::getId).containsExactly(otherEarlier);

        List<Reservation> all = reservationRepository.findAll().stream().filter(r -> r.getShopId() == shop).toList();
        assertThat(all).hasSize(5);

        // now = 예약 시각과 같음 → 아직 지나지 않아 제외(엄격한 <)
        assertThat(reservationRepository.findNeedsAction(shop, NOW)).extracting(Reservation::getId).containsExactly(earlier);
        assertThat(all.stream().filter(r -> r.needsAction(NOW)).map(Reservation::getId)).containsExactly(earlier);

        // now = 예약 시각 + 1초 → 그 예약도 지나서 포함(쿼리·엔티티 같은 결과, 예약 시각 순)
        LocalDateTime oneSecondLater = NOW.plusSeconds(1);
        assertThat(reservationRepository.findNeedsAction(shop, oneSecondLater)).extracting(Reservation::getId).containsExactly(earlier, atNow);
        assertThat(all.stream().filter(r -> r.needsAction(oneSecondLater)).map(Reservation::getId)).containsExactlyInAnyOrder(earlier, atNow);
    }

    private long reservation(long shop, long staff, long vehicle, LocalDateTime at, String status) {
        jdbc.update("INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, assignee_staff_id, created_by_staff_id, created_at, updated_at) "
            + "VALUES (?, ?, ?, ?, ?, ?, NOW(), NOW())", shop, vehicle, at, status, staff, staff);
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private long insert(String sql) {
        jdbc.update(sql);
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }
}
