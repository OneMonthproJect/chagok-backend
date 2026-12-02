package com.wanted.chagok.global.error;

/**
 * 길이를 모르는 요청 본문을 읽다가 상한(08 0.1, D-97)을 넘었을 때 {@code RequestBodyLimitFilter}의 입력 스트림이 던진다.
 * {@link GlobalExceptionHandler}가 400 {@code INVALID_INPUT}(fieldErrors 빈 배열)으로 바꾼다. 길이를 아는 요청은 필터가 먼저 거른다.
 */
public class RequestBodyTooLargeException extends RuntimeException {

    public RequestBodyTooLargeException() {
        super("request body too large");
    }
}
