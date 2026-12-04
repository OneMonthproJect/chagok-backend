package com.wanted.chagok.domain.part.api;

import java.util.List;

/**
 * part가 maintenance에 주는 읽기 계약 (API 83). 방문·차량 소유 확인은 호출한 쪽이 먼저 한다. 구현은 {@code PartUsageService}다.
 */
public interface PartUsageReader {

    /** 그 방문에 쓴 부품, {@code partId} 오름차순. 없으면 빈 목록. 사용 안 함 부품도 남은 기록이므로 포함한다. */
    List<PartUsageRef> findUsage(long shopId, String visitKey);
}
