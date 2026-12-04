package com.wanted.chagok.screen.visit.service;

import com.wanted.chagok.domain.account.api.StaffReader;
import com.wanted.chagok.domain.customer.api.ConsentHistoryEntry;
import com.wanted.chagok.domain.customer.api.CustomerReader;
import com.wanted.chagok.screen.visit.dto.ConsentHistoryResponse;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** API 66 고객 동의 이력 (P2-B5): customer의 이력에 account의 직원 이름을 붙인다. 소속 확인(404)은 customer 계약 한 곳이다. */
@Service
@Transactional(readOnly = true)
public class ConsentHistoryService {

    private final CustomerReader customerReader;
    private final StaffReader staffReader;

    public ConsentHistoryService(CustomerReader customerReader, StaffReader staffReader) {
        this.customerReader = customerReader;
        this.staffReader = staffReader;
    }

    /** 직원 이름은 한 번에 읽는다(N+1 없음). 비활성 직원의 이름도 나온다. */
    public List<ConsentHistoryResponse> find(long shopId, long customerId) {
        List<ConsentHistoryEntry> rows = customerReader.findConsentHistory(shopId, customerId);
        Map<Long, String> names = staffReader.findNames(shopId,
            rows.stream().map(ConsentHistoryEntry::changedByStaffId).distinct().toList());
        return rows.stream()
            .map(e -> new ConsentHistoryResponse(e.consent(), e.changedAt(), e.source(), e.changedByStaffId(),
                names.get(e.changedByStaffId())))
            .toList();
    }
}
