package com.wanted.chagok.global.web;

import com.wanted.chagok.global.error.BusinessException;
import java.util.Comparator;
import java.util.Map;
import java.util.function.Function;
import java.util.function.ToLongFunction;

/**
 * 목록 정렬 요청 {@code sort=필드,방향} 하나를 읽는 한 곳 (P2-E5 공통 목록 규약, chagok-docs#335 · chagok-backend#236).
 *
 * <p>허용 필드와 필드별 기본 방향은 API가 넘긴다. 값이 없으면 API 기본 정렬, 방향을 빼면 그 필드의 기본 방향. 허용하지 않는 필드·방향은
 * 400 {@code INVALID_INPUT}({@code fieldErrors[].field = "sort"}). 메모리 정렬은 {@link #comparator}로 하고 규칙은 둘이다:
 * 정렬 값이 없는(null) 행은 방향과 관계없이 맨 뒤, 같은 값끼리는 id 내림차순(쪽을 넘겨도 순서가 흔들리지 않게).
 *
 * <pre>{@code
 * SortSpec sort = SortSpec.parse(raw, Map.of("name", Direction.ASC, "createdAt", Direction.DESC), "createdAt");
 * list.sort(sort.comparator(KEYS.get(sort.field()), Item::id));
 * }</pre>
 */
public record SortSpec(String field, Direction direction) {

    public enum Direction { ASC, DESC }

    private static final String MESSAGE = "허용하지 않는 정렬입니다.";

    /**
     * @param raw          요청 값. 비면 기본 정렬
     * @param allowed      허용 필드 → 그 필드의 기본 방향
     * @param defaultField 값이 없을 때 쓸 필드(allowed 안에 있어야 한다)
     */
    public static SortSpec parse(String raw, Map<String, Direction> allowed, String defaultField) {
        if (raw == null || raw.isBlank()) {
            return new SortSpec(defaultField, allowed.get(defaultField));
        }
        String[] parts = raw.trim().split(",", -1);
        if (parts.length > 2) {
            throw BusinessException.invalidField("sort", MESSAGE);
        }
        String field = parts[0].trim();
        Direction fallback = allowed.get(field);
        if (fallback == null) {
            throw BusinessException.invalidField("sort", MESSAGE);
        }
        if (parts.length == 1) {
            return new SortSpec(field, fallback);
        }
        String dir = parts[1].trim().toLowerCase(java.util.Locale.ROOT);
        return switch (dir) {
            case "asc" -> new SortSpec(field, Direction.ASC);
            case "desc" -> new SortSpec(field, Direction.DESC);
            default -> throw BusinessException.invalidField("sort", MESSAGE);
        };
    }

    public boolean descending() {
        return direction == Direction.DESC;
    }

    /** 정렬 키로 비교: null은 방향과 관계없이 맨 뒤, 같으면 id 내림차순. */
    @SuppressWarnings("rawtypes")
    public <T> Comparator<T> comparator(Function<T, ? extends Comparable> key, ToLongFunction<T> id) {
        return comparator(key, Comparator.comparingLong(id).reversed());
    }

    /** 같은 값끼리의 순서를 API가 정할 때(기존 계약에 정해진 순서가 있는 48 등). null은 그대로 맨 뒤. */
    @SuppressWarnings({"rawtypes", "unchecked"})
    public <T> Comparator<T> comparator(Function<T, ? extends Comparable> key, Comparator<T> tie) {
        Comparator<T> byKey = (a, b) -> {
            Comparable ka = key.apply(a);
            Comparable kb = key.apply(b);
            if (ka == null || kb == null) {
                return ka == null ? (kb == null ? 0 : 1) : -1;
            }
            int c = ka.compareTo(kb);
            return descending() ? -c : c;
        };
        return byKey.thenComparing(tie);
    }
}
