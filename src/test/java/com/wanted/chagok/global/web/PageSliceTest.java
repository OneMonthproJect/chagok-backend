package com.wanted.chagok.global.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** P2-E5 메모리 쪽 자르기와 마지막 쪽 맞춤 (chagok-docs#335, 화면 F6과 같은 규칙). DB 없이 돈다. */
class PageSliceTest {

    private static final List<Integer> FIVE = IntStream.rangeClosed(1, 5).boxed().toList();

    @Test
    @DisplayName("쪽 크기대로 자르고 totalElements·totalPages는 전체 기준")
    void slices() {
        PageSlice<Integer> s = PageSlice.of(FIVE, PageLimit.of(1, 2));
        assertThat(s.items()).containsExactly(3, 4);
        assertThat(s.page()).isEqualTo(1);
        assertThat(s.size()).isEqualTo(2);
        assertThat(s.totalElements()).isEqualTo(5);
        assertThat(s.totalPages()).isEqualTo(3);
        assertThat(PageSlice.of(FIVE, PageLimit.of(2, 2)).items()).containsExactly(5);
    }

    @Test
    @DisplayName("요청 쪽이 마지막 쪽보다 크면 마지막 쪽(page가 실제 쪽)")
    void clampsToLastPage() {
        PageSlice<Integer> s = PageSlice.of(FIVE, PageLimit.of(9, 2));
        assertThat(s.page()).isEqualTo(2);
        assertThat(s.items()).containsExactly(5);
    }

    @Test
    @DisplayName("결과가 없으면 0쪽·빈 목록·totalPages 0")
    void empty() {
        PageSlice<Integer> s = PageSlice.of(List.of(), PageLimit.of(3, 20));
        assertThat(s.page()).isZero();
        assertThat(s.items()).isEmpty();
        assertThat(s.totalPages()).isZero();
        assertThat(PageSlice.lastPage(0)).isZero();
        assertThat(PageSlice.lastPage(4)).isEqualTo(3);
    }
}
