package com.wanted.chagok.domain.part.service;

import com.wanted.chagok.domain.part.api.PartStockReader;
import com.wanted.chagok.domain.part.entity.StockStatus;
import com.wanted.chagok.domain.part.repository.PartRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@link PartStockReader} 구현 (P2-E2, 57 {@code inventory}). 75 목록 쿼리({@code PartRepository#search}, 활성·재고 상태 거르기)를 건수만
 * 읽어 쓴다 — 품절·부족 경계를 여기서 다시 만들지 않는다. 셋 다 정비소 조건이 쿼리에 있다(07 I-3).
 */
@Service
@Transactional(readOnly = true)
public class PartStockService implements PartStockReader {

    private final PartRepository partRepository;

    public PartStockService(PartRepository partRepository) {
        this.partRepository = partRepository;
    }

    @Override
    public StockSummary summarize(long shopId) {
        return new StockSummary(count(shopId, null), count(shopId, StockStatus.OUT), count(shopId, StockStatus.LOW));
    }

    private long count(long shopId, StockStatus stock) {
        return partRepository.search(shopId, true, null, null, stock == null ? null : stock.name(), PageRequest.of(0, 1))
            .getTotalElements();
    }
}
