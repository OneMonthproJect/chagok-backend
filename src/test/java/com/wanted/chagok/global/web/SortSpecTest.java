package com.wanted.chagok.global.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.global.web.SortSpec.Direction;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** P2-E5 공통 목록 정렬 규약 (chagok-docs#335): 읽기·400·null 맨 뒤·같은 값 id 내림차순. DB 없이 돈다. */
class SortSpecTest {

    private static final Map<String, Direction> ALLOWED = Map.of("name", Direction.ASC, "date", Direction.DESC);

    record Row(long id, String name, LocalDate date) {
    }

    @Test
    @DisplayName("값이 없으면 기본 필드·그 기본 방향, 방향을 빼면 필드의 기본 방향, 대소문자·공백 무시")
    void parse() {
        assertThat(SortSpec.parse(null, ALLOWED, "date")).isEqualTo(new SortSpec("date", Direction.DESC));
        assertThat(SortSpec.parse("  ", ALLOWED, "date")).isEqualTo(new SortSpec("date", Direction.DESC));
        assertThat(SortSpec.parse("name", ALLOWED, "date")).isEqualTo(new SortSpec("name", Direction.ASC));
        assertThat(SortSpec.parse("name, DESC", ALLOWED, "date")).isEqualTo(new SortSpec("name", Direction.DESC));
        assertThat(SortSpec.parse("date,asc", ALLOWED, "date").descending()).isFalse();
    }

    @Test
    @DisplayName("허용하지 않는 필드·방향·모양은 400 INVALID_INPUT, fieldErrors[].field = sort")
    void invalid() {
        for (String raw : List.of("phone", "name,up", "name,asc,x", ",asc", "NAME")) {
            assertThatThrownBy(() -> SortSpec.parse(raw, ALLOWED, "date")).as(raw)
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.code()).isEqualTo(ErrorCode.INVALID_INPUT);
                    assertThat(e.fieldErrors()).extracting(f -> f.field()).containsExactly("sort");
                });
        }
    }

    @Test
    @DisplayName("null은 오름차순·내림차순 모두 맨 뒤, 같은 값은 id 내림차순")
    void nullsLastAndTie() {
        List<Row> rows = List.of(new Row(1, "가", null), new Row(2, "나", LocalDate.of(2026, 1, 1)),
            new Row(3, "다", LocalDate.of(2026, 3, 1)), new Row(4, "라", LocalDate.of(2026, 1, 1)), new Row(5, "마", null));

        SortSpec desc = new SortSpec("date", Direction.DESC);
        assertThat(rows.stream().sorted(desc.comparator(Row::date, Row::id)).map(Row::id).toList())
            .containsExactly(3L, 4L, 2L, 5L, 1L);
        SortSpec asc = new SortSpec("date", Direction.ASC);
        assertThat(rows.stream().sorted(asc.comparator(Row::date, Row::id)).map(Row::id).toList())
            .containsExactly(4L, 2L, 3L, 5L, 1L);
    }

    @Test
    @DisplayName("같은 값 순서를 API가 정할 수 있다(48: id 오름차순)")
    void customTie() {
        List<Row> rows = List.of(new Row(9, "가", null), new Row(2, "가", null), new Row(5, "가", null));
        SortSpec name = new SortSpec("name", Direction.ASC);
        assertThat(rows.stream().sorted(name.comparator(Row::name, Comparator.comparingLong(Row::id))).map(Row::id).toList())
            .containsExactly(2L, 5L, 9L);
    }

    @Test
    @DisplayName("이름 가나다순(한글 음절 순서)")
    void koreanName() {
        List<Row> rows = List.of(new Row(1, "하늘", null), new Row(2, "가람", null), new Row(3, "나래", null));
        SortSpec name = new SortSpec("name", Direction.ASC);
        assertThat(rows.stream().sorted(name.comparator(Row::name, Row::id)).map(Row::name).toList())
            .containsExactly("가람", "나래", "하늘");
    }
}
