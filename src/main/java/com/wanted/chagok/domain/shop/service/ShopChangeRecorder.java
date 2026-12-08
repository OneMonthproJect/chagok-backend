package com.wanted.chagok.domain.shop.service;

import com.wanted.chagok.domain.shop.entity.ShopChangeLog;
import com.wanted.chagok.domain.shop.repository.ShopChangeLogRepository;
import java.util.Objects;
import org.springframework.stereotype.Component;

/**
 * 사업장정보 변경 이력 한 곳 (P2-E1 계약 4장): 68·70·71·72(직원)와 관리자 54(D-104, {@code ADMIN})가 바꾼 칸마다 한 행. 값이 같으면 남기지 않는다.
 * 호출한 쪽 트랜잭션에서 저장한다(저장이 실패하면 이력도 남지 않는다).
 */
@Component
class ShopChangeRecorder {

    private final ShopChangeLogRepository repository;

    ShopChangeRecorder(ShopChangeLogRepository repository) {
        this.repository = repository;
    }

    /** 바뀌었다는 사실만 남기는 칸의 이후 값 */
    static final String MASKED = "변경됨";

    void byStaff(long shopId, long staffId, String field, String before, String after) {
        record(shopId, ShopChangeLog.STAFF, staffId, field, before, after);
    }

    /**
     * 대표자 연락처·사업자등록번호처럼 개인정보에 가까운 칸(사용자 결정 2026-12-04, BE#249 dyk816 리뷰): 값이 바뀌었는지는 실제 값으로 비교하되,
     * 이력에는 값 대신 이전 null · 이후 「변경됨」만 남긴다. 열람 범위가 정해지면 다시 본다.
     */
    void byStaffMasked(long shopId, long staffId, String field, String before, String after) {
        recordMasked(shopId, ShopChangeLog.STAFF, staffId, field, before, after);
    }

    /** 관리자 54 (D-104): {@code actorId}는 토큰의 {@code platform_admin.id}. */
    void byAdmin(long shopId, long adminId, String field, String before, String after) {
        record(shopId, ShopChangeLog.ADMIN, adminId, field, before, after);
    }

    /** 관리자 54의 사업자등록번호 (D-104): 68과 같이 값 대신 「변경됨」만. */
    void byAdminMasked(long shopId, long adminId, String field, String before, String after) {
        recordMasked(shopId, ShopChangeLog.ADMIN, adminId, field, before, after);
    }

    private void recordMasked(long shopId, String actorType, long actorId, String field, String before, String after) {
        if (!Objects.equals(before, after)) {
            repository.save(ShopChangeLog.of(shopId, actorType, actorId, field, null, MASKED));
        }
    }

    private void record(long shopId, String actorType, long actorId, String field, String before, String after) {
        if (!Objects.equals(before, after)) {
            repository.save(ShopChangeLog.of(shopId, actorType, actorId, field, before, after));
        }
    }
}
