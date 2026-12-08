package com.wanted.chagok.global.error;

/**
 * 429 응답에 {@code Retry-After}(남은 초, 올림)를 함께 보내야 하는 업무 예외 (08 0.1·0.3, D-97). 본문은 다른 업무 예외와 같은 모양이고
 * 헤더는 {@link GlobalExceptionHandler}가 붙인다.
 */
public class TooManyRequestsException extends BusinessException {

    private final long retryAfterSeconds;

    public TooManyRequestsException(ErrorCode code, long retryAfterSeconds) {
        super(code);
        this.retryAfterSeconds = Math.max(1, retryAfterSeconds);
    }

    public long retryAfterSeconds() {
        return retryAfterSeconds;
    }
}
