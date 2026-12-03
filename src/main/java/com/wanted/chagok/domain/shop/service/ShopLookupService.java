package com.wanted.chagok.domain.shop.service;

import com.wanted.chagok.domain.shop.dto.AddressSearchResponse;
import com.wanted.chagok.domain.shop.dto.BusinessStatusResponse;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.web.PageLimit;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 정비소 개설·정보 수정(S-10)을 돕는 외부 공공데이터 조회: API 59 주소 검색, 60 사업자 상태조회 (chagok-docs#317 02-2 D·E,
 * #315 ② 승인). 참고 조회만 한다 — DB를 읽거나 쓰지 않고 결과를 저장하지 않으며, 32·54 저장을 막지 않는다.
 *
 * <p>시연용 예외(E): {@code chagok.public-data.nts.demo-whitelist}는 {@code application-demo.yaml}에만 값이 있다. 기본·{@code prod}
 * 프로필에서는 비어 있어 동작하지 않는다(#277 안전장치 8, {@code DemoWhitelistProfileTest}). {@code prod,demo}를 함께 켜면
 * {@link DemoWhitelistGuard}가 기동을 막는다.
 */
@Service
public class ShopLookupService {

    /** 한 쪽 10건 고정 (#317 목록 쪽 나누기 통일). */
    static final int ADDRESS_PAGE_SIZE = 10;
    static final int KEYWORD_MIN = 2;
    static final int KEYWORD_MAX = 80;

    private final AddressSearchClient addressSearchClient;
    private final BusinessStatusClient businessStatusClient;
    private final Set<String> demoWhitelist;
    private final Clock clock;

    public ShopLookupService(AddressSearchClient addressSearchClient, BusinessStatusClient businessStatusClient,
        @Value("${chagok.public-data.nts.demo-whitelist:}") List<String> demoWhitelist, Clock clock) {
        this.addressSearchClient = addressSearchClient;
        this.businessStatusClient = businessStatusClient;
        this.demoWhitelist = demoWhitelist.stream().map(String::strip).filter(s -> !s.isEmpty()).collect(Collectors.toUnmodifiableSet());
        this.clock = clock;
    }

    /** API 59: 검색어 2~80자(앞뒤 공백 제거) → 쪽 번호(0 이상) → 외부 조회. 외부가 검색어를 거부하면 400 {@code keyword}. */
    public AddressSearchResponse searchAddress(String keyword, Integer page) {
        String trimmed = keyword == null ? "" : keyword.strip();
        if (trimmed.length() < KEYWORD_MIN) {
            throw BusinessException.invalidField("keyword", "2자 이상 입력해 주세요.");
        }
        if (trimmed.length() > KEYWORD_MAX) {
            throw BusinessException.invalidField("keyword", "80자 이하로 입력해 주세요.");
        }
        int p = PageLimit.of(page, ADDRESS_PAGE_SIZE).page();

        AddressSearchClient.Result result = addressSearchClient.search(trimmed, p, ADDRESS_PAGE_SIZE);
        return switch (result.kind()) {
            case INVALID_KEYWORD -> throw BusinessException.invalidField("keyword", "검색어를 바꿔 입력해 주세요.");
            case UNAVAILABLE -> new AddressSearchResponse(AddressSearchResponse.UNAVAILABLE, List.of(), p, ADDRESS_PAGE_SIZE, 0, 0);
            case OK -> new AddressSearchResponse(AddressSearchResponse.OK,
                result.items().stream()
                    .map(a -> new AddressSearchResponse.Item(a.roadAddress(), a.jibunAddress(), a.zipCode()))
                    .toList(),
                p, ADDRESS_PAGE_SIZE, result.totalCount(),
                (result.totalCount() + ADDRESS_PAGE_SIZE - 1) / ADDRESS_PAGE_SIZE);
        };
    }

    /** API 60: {@code brn}은 하이픈을 뺀 숫자 10자리. 시연용 예외 번호면 외부를 부르지 않는다. */
    public BusinessStatusResponse checkBusinessStatus(String brn) {
        LocalDateTime checkedAt = LocalDateTime.now(clock);
        if (demoWhitelist.contains(brn)) {
            return new BusinessStatusResponse(brn, BusinessStatusResponse.DEMO_EXCEPTION, null, checkedAt);
        }
        BusinessStatusClient.Result result = businessStatusClient.lookup(brn);
        return new BusinessStatusResponse(brn, result.kind().name(), result.closedDate(), checkedAt);
    }
}
