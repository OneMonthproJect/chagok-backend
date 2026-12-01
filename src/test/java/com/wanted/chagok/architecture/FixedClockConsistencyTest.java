package com.wanted.chagok.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 고정 Clock을 쓰는 테스트는 업무 날짜·시각을 모두 그 Clock에서 만든다(#177).
 *
 * <p>고정 Clock과 실제 시계를 섞으면, 날짜가 지나면서 두 시각의 앞뒤가 뒤집혀 어느 날 갑자기 실패한다
 * (2026-12-01 {@code ReservationCorrectionDbTest} 41 이력 순서). 그래서 고정 Clock을 만드는 테스트 파일에서는
 * {@code LocalDate·LocalDateTime·LocalTime·ZonedDateTime·OffsetDateTime·YearMonth}의 {@code now}를 인자 없이 또는
 * 시간대만 주어 부르지 않고, 시스템 Clock도 만들지 않는다. JWT 만료처럼 실제 시각이 필요한 {@code Instant}의 now는 허용한다.
 *
 * <p>LIMIT: 줄 단위 텍스트 검사라 호출이 여러 줄로 나뉘거나 정적 import한 now, 다른 파일 도우미 안의 실제 시계,
 * SQL의 NOW()는 보지 않는다. 고정 Clock 파일의 주석에 위 형태를 쓰면 실패한다(막는 쪽으로 틀린다).
 */
class FixedClockConsistencyTest {

    private static final Path TEST_ROOT = Path.of("src", "test", "java");
    private static final String SELF = FixedClockConsistencyTest.class.getSimpleName() + ".java";
    /** 고정점: 이 파일이 검사 대상에 없으면 경로나 판정이 틀린 것이다. */
    private static final String KNOWN_FIXED_CLOCK_TEST = "ReservationCorrectionDbTest.java";
    private static final Pattern FIXED_CLOCK = Pattern.compile("\\bClock\\.fixed\\(");
    private static final Pattern REAL_CLOCK = Pattern.compile(
        "\\b(LocalDateTime|LocalDate|LocalTime|ZonedDateTime|OffsetDateTime|YearMonth)\\.now\\(\\s*(\\)|ZoneId\\.|ZoneOffset\\.|ClockConfig\\.SEOUL)"
            + "|\\bClock\\.system(DefaultZone|UTC)?\\(");

    @Test
    @DisplayName("고정 Clock을 쓰는 테스트 파일에는 실제 시계(인자 없는·시간대만 준 now, 시스템 Clock)가 없다")
    void fixedClockTestsDoNotUseRealClock() throws IOException {
        List<String> checked = new ArrayList<>();
        List<String> violations = new ArrayList<>();
        try (Stream<Path> files = Files.walk(TEST_ROOT)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                if (file.getFileName().toString().equals(SELF)) {
                    continue;
                }
                List<String> lines = Files.readAllLines(file);
                if (lines.stream().noneMatch(line -> FIXED_CLOCK.matcher(line).find())) {
                    continue;
                }
                checked.add(file.getFileName().toString());
                for (int i = 0; i < lines.size(); i++) {
                    if (REAL_CLOCK.matcher(lines.get(i)).find()) {
                        violations.add(TEST_ROOT.relativize(file) + ":" + (i + 1) + "  " + lines.get(i).strip());
                    }
                }
            }
        }

        assertThat(checked).as("고정 Clock 테스트를 찾는 경로·판정 확인(%s)", TEST_ROOT).contains(KNOWN_FIXED_CLOCK_TEST);
        assertThat(violations)
            .as("고정 Clock 테스트에서는 실제 시계 대신 고정 Clock을 넘긴다")
            .isEmpty();
    }
}
