package com.wanted.chagok.seed;

import static org.assertj.core.api.Assertions.assertThat;

import com.wanted.chagok.global.auth.TestTermsAgreement;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 시연 시드 파일 정적 검사 (DB 없음, {@code ./gradlew build}에서 돈다).
 *
 * <p>{@code db/seed/run-demo-seed.sh}가 실행 전에 거부하는 조건과 07 7장·{@code db/seed/README.md} 규칙을 파일만 보고 확인한다.
 * 시드를 실제로 넣어 보는 확인은 {@link DemoSeedTest}(CI db-test)가 한다.
 */
class DemoSeedFileTest {

    private static final Path SEED = Path.of("db", "seed", "demo_seed.sql");

    @Test
    @DisplayName("V1-11 정적: run-demo-seed.sh가 거부하는 문장(DELETE·TRUNCATE·DROP·ALTER·CREATE·UPDATE)이 없고 실행할 문장이 있다")
    void seedPassesRunnerGuards() throws IOException {
        List<String> lines = Files.readAllLines(SEED, StandardCharsets.UTF_8);

        // run-demo-seed.sh: grep -qEv '^\s*(--.*)?$' → 주석·빈 줄만 있으면 거부
        assertThat(lines).anyMatch(l -> !l.matches("^\\s*(--.*)?$"));
        // run-demo-seed.sh: grep -Eiq '^\s*(delete|truncate|drop|alter|create|update)\b'
        Pattern forbidden = Pattern.compile("^\\s*(delete|truncate|drop|alter|create|update)\\b", Pattern.CASE_INSENSITIVE);
        assertThat(lines).noneMatch(l -> forbidden.matcher(l).find());
    }

    @Test
    @DisplayName("V1-11 정적: 날짜는 서울 날짜(오늘) 기준 상대값만, 비밀번호는 BCrypt 해시만 (평문·고정 날짜 없음)")
    void seedUsesRelativeDatesAndHashedPasswords() throws IOException {
        String sql = withoutComments(Files.readString(SEED, StandardCharsets.UTF_8));

        // 07 7장·chagok-docs#110: 오늘은 서울 날짜. MySQL 세션 시간대를 따르는 CURDATE()·NOW()는 쓰지 않는다
        assertThat(sql).contains("SET @today = DATE(CONVERT_TZ(UTC_TIMESTAMP(), '+00:00', '+09:00'));");
        assertThat(sql).doesNotContain("CURDATE()").doesNotContain("NOW()");
        // 약관 버전(terms_agreement.terms_version, #259)은 날짜 모양의 버전 문자열이지 날짜 값이 아니다. 현재 약관 버전 한 가지만 A·B 2행에 허용하고
        // (아래 개수로 확인), 그 밖의 날짜 모양 리터럴은 그대로 막는다
        String termsVersion = "'" + TestTermsAgreement.CURRENT_VERSION + "'";
        assertThat(sql.split(Pattern.quote(termsVersion), -1).length - 1).as("약관 버전 리터럴은 A·B 동의 2행뿐").isEqualTo(2);
        assertThat(Pattern.compile("'\\d{4}-\\d{2}-\\d{2}").matcher(sql.replace(termsVersion, "'<terms-version>'")).find())
            .as("고정 날짜 리터럴이 없어야 한다 (07 7장: 오늘 기준 상대값)").isFalse();
        assertThat(sql).doesNotContain("'1234'");
        assertThat(Pattern.compile("'\\$2[aby]\\$10\\$[./A-Za-z0-9]{53}'").matcher(sql).find())
            .as("BCrypt 해시가 있어야 한다").isTrue();
    }

    @Test
    @DisplayName("#259 정적: 정비소 C 임시 비밀번호는 시연 비밀번호(1234)와 다른 BCrypt 해시뿐이고, 정비소 D는 시드에 없으며 db/seed/local/은 Git에서 제외된다")
    void tempPasswordIsHashOnlyAndDemoShopDStaysLocal() throws IOException {
        String sql = withoutComments(Files.readString(SEED, StandardCharsets.UTF_8));

        // 시연 비밀번호 해시(@pw 하나)와 다른 BCrypt 해시가 하나 더 있다 = C 임시 비밀번호 해시. 원문은 파일 어디에도 없다(평문은 시험이 알 수 없다)
        Matcher hashes = Pattern.compile("'(\\$2[aby]\\$10\\$[./A-Za-z0-9]{53})'").matcher(sql);
        Set<String> distinct = new HashSet<>();
        while (hashes.find()) {
            distinct.add(hashes.group(1));
        }
        assertThat(distinct).as("시연 해시(1234)와 C 임시 해시, 두 개").hasSize(2);
        assertThat(sql).contains("'owner_c'");
        assertThat(sql).as("C의 최초 로그인 상태").containsPattern("'owner_c', '\\$2[aby]\\$10\\$[./A-Za-z0-9]{53}', '[^']+', 'OWNER', TRUE,");

        // D(5년 운영 통계용)는 로컬 전용: 시드에 정비소 D·owner_d가 없고 db/seed/local/은 .gitignore에 있다
        assertThat(sql).doesNotContain("owner_d");
        assertThat(Files.readAllLines(Path.of(".gitignore"), StandardCharsets.UTF_8)).contains("/db/seed/local/");
    }

    private static String withoutComments(String sql) {
        return sql.replaceAll("(?m)--[^\\n]*", "");
    }
}
