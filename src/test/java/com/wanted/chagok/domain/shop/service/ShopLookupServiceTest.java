package com.wanted.chagok.domain.shop.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.wanted.chagok.domain.shop.dto.AddressSearchResponse;
import com.wanted.chagok.domain.shop.dto.BusinessStatusResponse;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** API 59·60 서비스 규칙 (chagok-docs#317 02-2): 검색어·쪽 검증, 결과 변환, 시연용 예외. 외부 호출은 가짜 클라이언트. */
class ShopLookupServiceTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-03T01:15:00Z"), ZoneId.of("Asia/Seoul"));

    private final AddressSearchClient addressClient = mock(AddressSearchClient.class);
    private final BusinessStatusClient statusClient = mock(BusinessStatusClient.class);

    private ShopLookupService service(List<String> whitelist) {
        return new ShopLookupService(addressClient, statusClient, whitelist, CLOCK);
    }

    private static void expectField(Runnable call, String field, String reason) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(BusinessException.class, e -> {
            assertThat(e.code()).isEqualTo(ErrorCode.INVALID_INPUT);
            assertThat(e.fieldErrors()).singleElement().satisfies(f -> {
                assertThat(f.field()).isEqualTo(field);
                assertThat(f.reason()).isEqualTo(reason);
            });
        });
    }

    @Test
    @DisplayName("59 검색어: 앞뒤 공백 제거 뒤 2~80자, 아니면 400 keyword. 외부를 부르지 않는다")
    void keywordRules() {
        ShopLookupService service = service(List.of());
        expectField(() -> service.searchAddress(null, null), "keyword", "2자 이상 입력해 주세요.");
        expectField(() -> service.searchAddress("  가 ", null), "keyword", "2자 이상 입력해 주세요.");
        expectField(() -> service.searchAddress("가".repeat(81), null), "keyword", "80자 이하로 입력해 주세요.");
        expectField(() -> service.searchAddress("세종대로", -1), "page", "0 이상이어야 합니다.");
        verify(addressClient, never()).search(anyString(), anyInt(), anyInt());
    }

    @Test
    @DisplayName("59 정상: 한 쪽 10건, totalPages 올림, 공백 지운 검색어로 조회")
    void addressOk() {
        when(addressClient.search("세종대로", 1, 10)).thenReturn(new AddressSearchClient.Result(AddressSearchClient.Kind.OK,
            List.of(new AddressSearchClient.Address("서울특별시 중구 세종대로 110", "서울특별시 중구 태평로1가 31", "04524")), 21));

        AddressSearchResponse response = service(List.of()).searchAddress("  세종대로 ", 1);

        assertThat(response).isEqualTo(new AddressSearchResponse("OK",
            List.of(new AddressSearchResponse.Item("서울특별시 중구 세종대로 110", "서울특별시 중구 태평로1가 31", "04524")), 1, 10, 21, 3));
    }

    @Test
    @DisplayName("59·73 쪽 번호 상한 없음: Integer.MAX_VALUE-1·MAX_VALUE도 400 없이 그대로 클라이언트에 넘기고 응답 page에 싣는다 (chagok-backend#312 SEC-B3-1)")
    void addressHugePagePassesThrough() {
        for (int page : new int[] {Integer.MAX_VALUE - 1, Integer.MAX_VALUE}) {
            when(addressClient.search("세종대로", page, 10)).thenReturn(new AddressSearchClient.Result(AddressSearchClient.Kind.OK, List.of(), 21));

            assertThat(service(List.of()).searchAddress("세종대로", page))
                .isEqualTo(new AddressSearchResponse("OK", List.of(), page, 10, 21, 3));
            verify(addressClient).search("세종대로", page, 10);
        }
    }

    @Test
    @DisplayName("59 이용 불가 → 200 UNAVAILABLE + 빈 목록·건수 0, 외부가 검색어를 거부 → 400 keyword")
    void addressUnavailableAndInvalid() {
        when(addressClient.search("세종대로", 0, 10)).thenReturn(new AddressSearchClient.Result(AddressSearchClient.Kind.UNAVAILABLE, List.of(), 0));
        assertThat(service(List.of()).searchAddress("세종대로", null))
            .isEqualTo(new AddressSearchResponse("UNAVAILABLE", List.of(), 0, 10, 0, 0));

        when(addressClient.search("세종%%", 0, 10)).thenReturn(new AddressSearchClient.Result(AddressSearchClient.Kind.INVALID_KEYWORD, List.of(), 0));
        expectField(() -> service(List.of()).searchAddress("세종%%", null), "keyword", "검색어를 바꿔 입력해 주세요.");
    }

    @Test
    @DisplayName("60: 외부 결과를 상태 이름 그대로, 확인 시각은 서버 서울 시각")
    void businessStatus() {
        when(statusClient.lookup("1234567890")).thenReturn(new BusinessStatusClient.Result(BusinessStatusClient.Kind.CLOSED, LocalDate.of(2025, 1, 31)));

        assertThat(service(List.of("0000000001")).checkBusinessStatus("1234567890")).isEqualTo(new BusinessStatusResponse(
            "1234567890", "CLOSED", LocalDate.of(2025, 1, 31), LocalDateTime.of(2026, 12, 3, 10, 15)));
    }

    @Test
    @DisplayName("60 시연용 예외: 화이트리스트 번호는 외부를 부르지 않고 DEMO_EXCEPTION, 목록이 비면 동작하지 않음")
    void demoWhitelist() {
        assertThat(service(List.of(" 0000000001", "0000000002")).checkBusinessStatus("0000000001").status()).isEqualTo("DEMO_EXCEPTION");
        verify(statusClient, never()).lookup(anyString());

        when(statusClient.lookup("0000000001")).thenReturn(new BusinessStatusClient.Result(BusinessStatusClient.Kind.UNAVAILABLE, null));
        assertThat(service(List.of()).checkBusinessStatus("0000000001").status()).isEqualTo("UNAVAILABLE");
        assertThat(service(List.of("")).checkBusinessStatus("0000000001").status()).isEqualTo("UNAVAILABLE");
    }
}
