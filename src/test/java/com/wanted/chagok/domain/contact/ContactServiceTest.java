package com.wanted.chagok.domain.contact;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.wanted.chagok.domain.contact.dto.ContactCreateRequest;
import com.wanted.chagok.domain.contact.dto.ContactCreateResponse;
import com.wanted.chagok.domain.contact.entity.ContactLog;
import com.wanted.chagok.domain.contact.entity.ContactResult;
import com.wanted.chagok.domain.contact.repository.ContactLogRepository;
import com.wanted.chagok.domain.contact.service.ContactService;
import com.wanted.chagok.domain.customer.api.CustomerWriter;
import com.wanted.chagok.domain.customer.api.CustomerRef;
import com.wanted.chagok.domain.customer.api.CustomerStatus;
import com.wanted.chagok.global.config.ClockConfig;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * API 29 연락 결과 기록과 "연락함(날짜)" 꼬리표 값 조회 (04 F-CON-02, 07 4.3, D-59). Repository·customer는 가짜(DB 없음).
 * 실제 표 저장·30일 경계·정비소 격리는 {@code ContactDbTest}가 본다.
 */
class ContactServiceTest {

    private static final long SHOP = 3L;
    private static final long STAFF = 7L;
    private static final long CUSTOMER = 40L;

    // 2026-11-24 15:00 (Asia/Seoul)
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-24T06:00:00Z"), ClockConfig.SEOUL);

    private final ContactLogRepository repository = mock(ContactLogRepository.class);
    private final CustomerWriter customerWriter = mock(CustomerWriter.class);
    private final ContactService service = new ContactService(repository, customerWriter, clock);

    private static CustomerRef customerRef(CustomerStatus status) {
        return new CustomerRef(CUSTOMER, "김민수", "010-0000-0001", true, List.of(), 0, status);
    }

    @BeforeEach
    void ownedActiveCustomer() {
        when(customerWriter.lockCustomerForContact(SHOP, CUSTOMER)).thenReturn(customerRef(CustomerStatus.ACTIVE));
    }

    @Test
    @DisplayName("K16 비활성 고객의 연락 결과는 기록할 수 있다")
    void recordForInactiveCustomer() {
        when(customerWriter.lockCustomerForContact(SHOP, CUSTOMER)).thenReturn(customerRef(CustomerStatus.INACTIVE));
        saveAssignsId();

        assertThat(service.record(SHOP, STAFF, new ContactCreateRequest(CUSTOMER, ContactResult.CONTACTED, null)).contactId())
            .isEqualTo(15L);
    }

    @Test
    @DisplayName("K18 익명화 고객의 연락 결과는 409 INVALID_STATUS_TRANSITION이고 저장하지 않는다")
    void recordForAnonymizedCustomer() {
        when(customerWriter.lockCustomerForContact(SHOP, CUSTOMER)).thenReturn(customerRef(CustomerStatus.ANONYMIZED));

        assertThatThrownBy(() -> service.record(SHOP, STAFF, new ContactCreateRequest(CUSTOMER, ContactResult.CONTACTED, null)))
            .isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_STATUS_TRANSITION));
        verify(repository, never()).save(any(ContactLog.class));
    }

    private void saveAssignsId() {
        when(repository.save(any(ContactLog.class))).thenAnswer(inv -> {
            ContactLog log = inv.getArgument(0);
            ReflectionTestUtils.setField(log, "id", 15L);
            return log;
        });
    }

    @Test
    @DisplayName("기록: 소유 확인 → 저장. 정비소·기록한 계정은 토큰의 값, contacted_at은 Clock, 응답은 {contactId}")
    void record() {
        saveAssignsId();

        ContactCreateResponse response = service.record(SHOP, STAFF, new ContactCreateRequest(CUSTOMER, ContactResult.CONTACTED, "다음 주 방문 예정"));

        assertThat(response.contactId()).isEqualTo(15L);
        verify(customerWriter).lockCustomerForContact(SHOP, CUSTOMER);
        ArgumentCaptor<ContactLog> saved = ArgumentCaptor.forClass(ContactLog.class);
        verify(repository).save(saved.capture());
        ContactLog log = saved.getValue();
        assertThat(log.getShopId()).isEqualTo(SHOP);
        assertThat(log.getCustomerId()).isEqualTo(CUSTOMER);
        assertThat(log.getStaffId()).isEqualTo(STAFF);
        assertThat(log.getResult()).isEqualTo(ContactResult.CONTACTED);
        assertThat(log.getMemo()).isEqualTo("다음 주 방문 예정");
        assertThat(log.getContactedAt()).isEqualTo(LocalDateTime.of(2026, 11, 24, 15, 0));
    }

    @Test
    @DisplayName("결과 6개 값을 모두 기록할 수 있고 연락 거부도 기록만 한다 (자동 동의 해제 없음 — customer 쓰기 호출 없음)")
    void allSixResults() {
        saveAssignsId();

        for (ContactResult result : ContactResult.values()) {
            service.record(SHOP, STAFF, new ContactCreateRequest(CUSTOMER, result, null));
        }

        ArgumentCaptor<ContactLog> saved = ArgumentCaptor.forClass(ContactLog.class);
        verify(repository, org.mockito.Mockito.times(6)).save(saved.capture());
        assertThat(saved.getAllValues()).extracting(ContactLog::getResult)
            .containsExactly(ContactResult.RESERVED, ContactResult.ABSENT, ContactResult.ALREADY_DONE,
                ContactResult.CONTACTED, ContactResult.WRONG_NUMBER, ContactResult.REFUSED);
        verify(customerWriter, org.mockito.Mockito.times(6)).lockCustomerForContact(SHOP, CUSTOMER);
        org.mockito.Mockito.verifyNoMoreInteractions(customerWriter); // 동의 해제(22)는 화면이 따로 부른다
    }

    @Test
    @DisplayName("N5 메모: 없음·null·빈 문자열·공백만이면 null, 그 밖에는 앞뒤 공백을 뺀 값, 200자는 그대로")
    void memoNormalization() {
        saveAssignsId();
        String max = "가".repeat(200);

        for (String memo : new String[] {null, "", "   ", "  저녁 연락  ", max}) {
            service.record(SHOP, STAFF, new ContactCreateRequest(CUSTOMER, ContactResult.ABSENT, memo));
        }

        ArgumentCaptor<ContactLog> saved = ArgumentCaptor.forClass(ContactLog.class);
        verify(repository, org.mockito.Mockito.times(5)).save(saved.capture());
        assertThat(saved.getAllValues()).extracting(ContactLog::getMemo).containsExactly(null, null, null, "저녁 연락", max);
    }

    @Test
    @DisplayName("메모가 없거나 공백뿐이면 null로 저장한다")
    void blankMemoIsNull() {
        saveAssignsId();

        service.record(SHOP, STAFF, new ContactCreateRequest(CUSTOMER, ContactResult.ABSENT, "   "));
        service.record(SHOP, STAFF, new ContactCreateRequest(CUSTOMER, ContactResult.ABSENT, null));

        ArgumentCaptor<ContactLog> saved = ArgumentCaptor.forClass(ContactLog.class);
        verify(repository, org.mockito.Mockito.times(2)).save(saved.capture());
        assertThat(saved.getAllValues()).extracting(ContactLog::getMemo).containsOnlyNulls();
    }

    @Test
    @DisplayName("X 격리: 다른 정비소·없는 고객이면 customer의 404가 그대로 나가고 저장하지 않는다")
    void otherShopsCustomer() {
        when(customerWriter.lockCustomerForContact(SHOP, CUSTOMER)).thenThrow(new BusinessException(ErrorCode.NOT_FOUND));

        assertThatThrownBy(() -> service.record(SHOP, STAFF, new ContactCreateRequest(CUSTOMER, ContactResult.CONTACTED, null)))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.NOT_FOUND));

        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("꼬리표 값: 기록일 D부터 D+29일까지(오늘 - 29일의 0시 이후) 기록을 고객 id 묶음으로 한 번에 읽고, 가장 늦은 기록의 날짜(날짜만)를 준다")
    void recentContactDates() {
        LocalDateTime since = LocalDate.of(2026, 10, 26).atStartOfDay(); // 기록일 D부터 D+29일까지 값 — 오늘 2026-11-24는 D+29인 10-26부터 포함
        ContactLogRepository.LatestContact row = latest(CUSTOMER, LocalDateTime.of(2026, 11, 20, 9, 30));
        when(repository.findLatestContactedAtSince(SHOP, List.of(CUSTOMER, 41L), since)).thenReturn(List.of(row));

        Map<Long, LocalDate> dates = service.findRecentContactDates(SHOP, List.of(CUSTOMER, 41L));

        assertThat(dates).containsExactly(Map.entry(CUSTOMER, LocalDate.of(2026, 11, 20)));
        verify(repository).findLatestContactedAtSince(SHOP, List.of(CUSTOMER, 41L), since);
    }

    @Test
    @DisplayName("고객이 없으면 빈 Map이고 조회하지 않는다")
    void noCustomers() {
        assertThat(service.findRecentContactDates(SHOP, List.of())).isEmpty();

        verifyNoInteractions(repository);
    }

    @Test
    @DisplayName("연락 후 미예약 후보(57·58 R3 공용): 오늘 포함 최근 30일, 고객별 가장 최근 결과가 부재·연락함인 것만, 늦은 순")
    void recentNoReservationCandidates() {
        LocalDateTime at = LocalDateTime.of(2026, 11, 20, 10, 0);
        when(repository.findInPeriod(SHOP, LocalDate.of(2026, 10, 26).atStartOfDay(), LocalDate.of(2026, 11, 25).atStartOfDay()))
            .thenReturn(List.of(   // 저장소는 연락 시각 순
                ContactLog.record(SHOP, 10, ContactResult.ABSENT, null, at, 1),
                ContactLog.record(SHOP, 20, ContactResult.ABSENT, null, at, 1),
                ContactLog.record(SHOP, 30, ContactResult.REFUSED, null, at, 1),          // 거부 → 빠짐
                ContactLog.record(SHOP, 20, ContactResult.RESERVED, null, at.plusHours(1), 1), // 20은 마지막이 예약함 → 빠짐
                ContactLog.record(SHOP, 40, ContactResult.CONTACTED, null, at.plusHours(2), 1),
                ContactLog.record(SHOP, 50, ContactResult.WRONG_NUMBER, null, at.plusHours(3), 1)));

        assertThat(service.findRecentNoReservationCandidates(SHOP))
            .extracting(c -> c.customerId() + ":" + c.result())
            .containsExactly("40:CONTACTED", "10:ABSENT");
    }

    private static ContactLogRepository.LatestContact latest(long customerId, LocalDateTime contactedAt) {
        return new ContactLogRepository.LatestContact() {
            @Override
            public Long getCustomerId() {
                return customerId;
            }

            @Override
            public LocalDateTime getContactedAt() {
                return contactedAt;
            }
        };
    }
}
