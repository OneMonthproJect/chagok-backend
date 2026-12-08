package com.wanted.chagok.global.web;

import java.util.List;

/**
 * 메모리에 모은 목록 전체에서 한 쪽을 자르는 한 곳 (P2-E5 공통 목록 규약, chagok-docs#335 · chagok-backend#236).
 *
 * <p>요청 쪽이 마지막 쪽보다 크면 마지막 쪽을 돌려준다({@code page}가 실제 쪽, 화면 F6과 같은 규칙). 결과가 없으면 0쪽·빈 목록.
 * 쪽 나누기를 DB가 하는 목록은 {@link #lastPage}로 같은 규칙을 맞춘다.
 */
public record PageSlice<T>(List<T> items, int page, int size, long totalElements, int totalPages) {

    public static <T> PageSlice<T> of(List<T> all, PageLimit limit) {
        int total = all.size();
        int totalPages = totalPages(total, limit.size());
        int page = Math.min(limit.page(), lastPage(totalPages));
        int from = Math.min(page * limit.size(), total);
        int to = Math.min(from + limit.size(), total);
        return new PageSlice<>(List.copyOf(all.subList(from, to)), page, limit.size(), total, totalPages);
    }

    public static int totalPages(long totalElements, int size) {
        return (int) ((totalElements + size - 1) / size);
    }

    /** 마지막 쪽 번호(0부터). 결과가 없으면 0. */
    public static int lastPage(int totalPages) {
        return Math.max(totalPages - 1, 0);
    }
}
