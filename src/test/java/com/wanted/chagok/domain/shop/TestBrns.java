package com.wanted.chagok.domain.shop;

import java.util.concurrent.ThreadLocalRandom;

/**
 * D-104(chagok-docs#349): 다른 정비소와 같은 사업자등록번호는 32·54·68이 409로 막는다. 커밋하는 DB 시험이 남긴 정비소와 겹치지 않게, 시험마다
 * 새 번호를 쓴다. 9로 시작해 시연 시드 번호(0000000001 등)와도 겹치지 않는다.
 */
public final class TestBrns {

    private TestBrns() {
    }

    /** 숫자 10자리(저장 형식). */
    public static String unique() {
        return "9" + String.format("%09d", ThreadLocalRandom.current().nextLong(1_000_000_000L));
    }

    /** 입력 형식 {@code 123-45-67890} — 서버가 하이픈을 빼고 비교·저장하는지 볼 때. */
    public static String hyphenated(String digits) {
        return digits.substring(0, 3) + "-" + digits.substring(3, 5) + "-" + digits.substring(5);
    }
}
