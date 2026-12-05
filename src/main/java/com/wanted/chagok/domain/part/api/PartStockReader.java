package com.wanted.chagok.domain.part.api;

/**
 * part가 다른 패키지에 주는 읽기 계약 (P2-E2, 57 오늘 운영 브리핑의 {@code inventory}, 계약 chagok-docs#335 issuecomment-7406155741 4장).
 * 구현은 {@code domain.part}의 service가 한다. 소비자는 {@code screen/target}(57)이다(CONVENTIONS 3장).
 */
public interface PartStockReader {

    /**
     * 사용 중(active) 부품의 품목 수와 그 가운데 품절·부족 품목 수. 품절·부족 경계는 75 목록과 같은 한 곳({@code StockStatus}, 75의
     * {@code stock} 거르기)이다. 수량은 합치지 않고 품목 수만 센다. 부품이 없으면 0·0·0.
     *
     * @param shopId 로그인한 계정의 정비소 (요청 값이 아니다, 07 I-3)
     */
    StockSummary summarize(long shopId);

    /**
     * @param total 사용 중 부품 품목 수
     * @param out   그 가운데 품절(현재고 0)
     * @param low   그 가운데 부족(0 &lt; 현재고 ≤ 안전재고, 안전재고 0이면 없음)
     */
    record StockSummary(long total, long out, long low) {
    }
}
