package com.wanted.chagok.domain.shop.service;

import com.wanted.chagok.domain.shop.entity.ShopChangeLog;
import com.wanted.chagok.domain.shop.repository.ShopChangeLogRepository;
import java.util.Objects;
import org.springframework.stereotype.Component;

/**
 * 사업장정보 변경 이력 한 곳 (P2-E1 계약 4장): 68·70·71·72(직원)와 관리자 54가 바꾼 칸마다 한 행. 값이 같으면 남기지 않는다.
 * 호출한 쪽 트랜잭션에서 저장한다(저장이 실패하면 이력도 남지 않는다).
 */
@Component
class ShopChangeRecorder {

    private final ShopChangeLogRepository repository;

    ShopChangeRecorder(ShopChangeLogRepository repository) {
        this.repository = repository;
    }

    void byStaff(long shopId, long staffId, String field, String before, String after) {
        record(shopId, ShopChangeLog.STAFF, staffId, field, before, after);
    }

    void byAdmin(long shopId, long adminId, String field, String before, String after) {
        record(shopId, ShopChangeLog.ADMIN, adminId, field, before, after);
    }

    private void record(long shopId, String actorType, long actorId, String field, String before, String after) {
        if (!Objects.equals(before, after)) {
            repository.save(ShopChangeLog.of(shopId, actorType, actorId, field, before, after));
        }
    }
}
