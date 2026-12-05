package com.wanted.chagok.domain.contact.service;

import java.util.Optional;
import com.wanted.chagok.domain.contact.api.ContactLink;
import com.wanted.chagok.domain.contact.api.ContactReader;
import com.wanted.chagok.domain.contact.api.ContactRef;
import com.wanted.chagok.domain.contact.api.ContactWriter;
import com.wanted.chagok.domain.contact.dto.ContactCreateRequest;
import com.wanted.chagok.domain.contact.dto.ContactCreateResponse;
import com.wanted.chagok.domain.contact.entity.ContactLog;
import com.wanted.chagok.domain.contact.entity.ContactResult;
import com.wanted.chagok.domain.contact.repository.ContactLogRepository;
import com.wanted.chagok.domain.customer.api.CustomerWriter;
import com.wanted.chagok.domain.customer.api.CustomerRef;
import com.wanted.chagok.domain.customer.api.CustomerStatus;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 연락 결과 기록(API 29)과 "연락함(날짜)" 꼬리표 값 조회. 다른 도메인은 {@code customer.api}로만 부른다 — 고객이 이
 * 정비소 고객인지 확인할 때뿐이다 (chagok-docs#263 결정 (a), CONVENTIONS 3장). 연락 결과는 기록만 하고 다른 데이터를
 * 바꾸지 않는다: "연락 거부"도 동의를 자동으로 해제하지 않고(화면이 확인 대화상자를 띄운 뒤 22로 해제), 문자도 보내지 않는다.
 */
@Service
public class ContactService implements ContactReader, ContactWriter {

    /** "연락함(날짜)" 꼬리표를 보여 주는 기간(일, D-59). 이 기준은 이 상수 한 곳에만 둔다. */
    static final int TAG_DAYS = 30;

    private final ContactLogRepository contactLogRepository;
    private final CustomerWriter customerWriter;
    private final Clock clock;

    public ContactService(ContactLogRepository contactLogRepository, CustomerWriter customerWriter, Clock clock) {
        this.contactLogRepository = contactLogRepository;
        this.customerWriter = customerWriter;
        this.clock = clock;
    }

    /**
     * API 29 연락 결과 기록 (04 F-CON-02, 08 29번). 순서: 고객이 이 정비소 고객인지(아니면 404, 다른 정비소·없는 id 같은 응답, X) →
     * 저장. 동의 여부는 보지 않는다(대상에서 빠진 고객의 지난 연락도 기록할 수 있어야 하고, 안내 수신 동의의 판단은 14·28에서 한다).
     * {@code contacted_at}은 서버 {@code Clock}, 기록한 계정은 토큰의 값이다. 수정·삭제 API는 없다.
     */
    @Transactional
    public ContactCreateResponse record(long shopId, long staffId, ContactCreateRequest request) {
        // 고객 행을 잠가 읽는다: 익명화(49)와 겹쳐도 익명화 확인과 저장 사이에 고객 상태가 바뀌지 않는다(익명화된 고객에게 메모가 남지 않게).
        CustomerRef customer = customerWriter.lockCustomerForContact(shopId, request.customerId());
        // 비활성 고객의 연락은 기록할 수 있지만 익명화 고객은 안 된다 (04 F-CUS-10 K16·K18)
        if (customer.status() == CustomerStatus.ANONYMIZED) {
            throw new BusinessException(ErrorCode.INVALID_STATUS_TRANSITION);
        }
        ContactLog saved = contactLogRepository.save(ContactLog.record(shopId, request.customerId(), request.result(),
            request.memo(), LocalDateTime.now(clock), staffId));
        return new ContactCreateResponse(saved.getId());
    }

    @Override
    @Transactional
    public int clearMemosForAnonymization(long shopId, long customerId) {
        return contactLogRepository.clearMemos(shopId, customerId);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean existsAnyContact(long shopId, long customerId) {
        return contactLogRepository.existsByShopIdAndCustomerId(shopId, customerId);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, LocalDate> findRecentContactDates(long shopId, Collection<Long> customerIds) {
        if (customerIds.isEmpty()) {
            return Map.of();
        }
        // 기록한 날 D부터 D+29일까지 값이 있고 D+30일부터 없다(08 14 contactedAt): 오늘이 D+29이면 D의 0시부터 포함한다
        LocalDateTime since = LocalDate.now(clock).minusDays(TAG_DAYS - 1L).atStartOfDay();
        Map<Long, LocalDate> latest = new LinkedHashMap<>();
        for (ContactLogRepository.LatestContact row : contactLogRepository
            .findLatestContactedAtSince(shopId, customerIds, since)) {
            latest.put(row.getCustomerId(), row.getContactedAt().toLocalDate());
        }
        return latest;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ContactLink> findOwnedContact(long shopId, long contactLogId) {
        return contactLogRepository.findByIdAndShopId(contactLogId, shopId)
            .map(c -> new ContactLink(c.getId(), c.getCustomerId(), c.getResult().name()));
    }

    @Override
    @Transactional(readOnly = true)
    public List<Long> findReservedContactIds(long shopId, LocalDateTime from, LocalDateTime toExclusive) {
        return contactLogRepository.findInPeriod(shopId, from, toExclusive).stream()
            .filter(c -> c.getResult() == ContactResult.RESERVED).map(ContactLog::getId).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<ContactRef> findContactsInPeriod(long shopId, LocalDateTime from, LocalDateTime toExclusive) {
        return contactLogRepository.findInPeriod(shopId, from, toExclusive).stream()
            .map(c -> new ContactRef(c.getCustomerId(), c.getResult().name(), c.getContactedAt()))
            .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<ContactRef> findRecentNoReservationCandidates(long shopId) {
        LocalDate today = LocalDate.now(clock);
        Map<Long, ContactRef> latest = new LinkedHashMap<>();
        // 연락 시각 순으로 오므로 나중 것이 덮어 고객별 가장 최근 기록이 남는다
        findContactsInPeriod(shopId, today.minusDays(TAG_DAYS - 1L).atStartOfDay(), today.plusDays(1).atStartOfDay())
            .forEach(c -> latest.put(c.customerId(), c));
        return latest.values().stream()
            .filter(c -> NO_RESERVATION_RESULTS.contains(c.result()))
            .sorted(Comparator.comparing(ContactRef::contactedAt).reversed().thenComparing(ContactRef::customerId))
            .toList();
    }

    /** 「연락 후 미예약」으로 보는 가장 최근 연락 결과 — 예약함·이미 정비함·번호 오류·연락 거부는 다시 권할 대상이 아니다 */
    private static final Set<String> NO_RESERVATION_RESULTS = Set.of(ContactResult.ABSENT.name(), ContactResult.CONTACTED.name());
}
