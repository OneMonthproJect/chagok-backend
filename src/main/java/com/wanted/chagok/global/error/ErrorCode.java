package com.wanted.chagok.global.error;

import org.springframework.http.HttpStatus;

/**
 * 08 0.3 에러 코드와 1:1. P0-핵심 11개, P0-나머지 3개({@code MECHANIC_SLOT_CONFLICT},
 * {@code ASSIGNEE_CHANGE_CLOSED}, {@code EDIT_PERIOD_EXPIRED}), P1 7개(#142)를 둔다.
 *
 * <p>P0-나머지 기능 이슈는 이 파일을 고치지 않고 여기 있는 코드를 쓴다(#45). 모자라면 #45에 추가를 요청한다.
 * P1 코드도 #142에서 한 번에 더했다. 08에 없는 코드가 필요하면 chagok-docs 문서 PR이 먼저다(CONVENTIONS 6장).
 * {@code message}는 화면에 그대로 보여 줄 수 있는 한국어 문장이다.
 */
public enum ErrorCode {

    AUTH_REQUIRED(HttpStatus.UNAUTHORIZED, "로그인이 필요합니다."),
    LOGIN_FAILED(HttpStatus.UNAUTHORIZED, "아이디 또는 비밀번호가 맞지 않습니다."),
    FORBIDDEN(HttpStatus.FORBIDDEN, "이 기능을 사용할 권한이 없습니다."),
    NOT_FOUND(HttpStatus.NOT_FOUND, "찾을 수 없습니다."),
    INVALID_INPUT(HttpStatus.BAD_REQUEST, "입력값을 확인해 주세요."),
    RESERVATION_PAST_DATE(HttpStatus.BAD_REQUEST, "지난 날짜로는 예약할 수 없습니다."),
    RESERVATION_ACTIVE_EXISTS(HttpStatus.CONFLICT, "이 차량에는 이미 유효한 예약이 있습니다."),
    INVALID_STATUS_TRANSITION(HttpStatus.CONFLICT, "지금 상태에서는 할 수 없는 변경입니다."),
    CONFLICT(HttpStatus.CONFLICT, "이미 사용 중인 값입니다."),
    CONCURRENT_MODIFICATION(HttpStatus.CONFLICT, "다른 직원이 먼저 수정했습니다. 최신 내용을 다시 불러와 주세요."),
    // 08 0.2대로 서버는 500이면 그 요청의 변경을 되돌린다(05 POL-122). 「저장되었는지 확인」은 응답 없음(POL-125)의 처리라 쓰지 않는다(#280).
    // 문구는 프론트 기본 문구(chagok-frontend shared/api/client.ts DEFAULT_MESSAGES.INTERNAL_ERROR)와 같다.
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "일시적인 오류가 발생했습니다. 입력한 내용은 그대로 있습니다."),

    // P0-나머지 (08 0.3, #45)
    /**
     * 같은 담당에 시간이 겹치는 유효 예약이 있음 (D-51, D-21 개정: 시작~끝 구간이 겹침, 끝 = 다음 시작은 겹치지 않음. 모두 1칸이면 「같은 시작 시각」과 같다).
     * {@code details}에 {@code { "reservationId": n }} — 여럿이면 시작이 가장 이른 것 (08 0.3).
     */
    MECHANIC_SLOT_CONFLICT(HttpStatus.CONFLICT, "이 정비사는 해당 시각에 이미 예약이 있습니다. 다른 시각이나 다른 담당을 선택해 주세요."),
    /** 담당 재배정 마감(예약 날짜 전날까지)이 지났거나 지난 날짜 예약 (D-53). 진행중 예약은 INVALID_STATUS_TRANSITION. */
    ASSIGNEE_CHANGE_CLOSED(HttpStatus.CONFLICT, "지금은 담당 정비사를 바꿀 수 없습니다."),
    /** 정비사의 수정·정정 기간(3일) 초과 (D-53·D-55). */
    EDIT_PERIOD_EXPIRED(HttpStatus.FORBIDDEN, "수정할 수 있는 기간이 지났습니다."),

    // P1 (08 0.3, #142). 각 기능 이슈는 이 파일을 고치지 않고 여기 있는 코드를 쓴다
    /** 정지된 정비소 계정 로그인 (F-ADM-02, L15). */
    SHOP_SUSPENDED(HttpStatus.FORBIDDEN, "정지된 정비소입니다. 서비스 관리자에게 문의해 주세요."),
    /** 임시 비밀번호 상태에서 08 0.6 허용 API(03·24) 밖 호출 (D-60). */
    PASSWORD_CHANGE_REQUIRED(HttpStatus.FORBIDDEN, "비밀번호를 먼저 변경해 주세요."),
    /** 현재 버전 이용약관에 동의하지 않은 정비소의 사장이 08 0.6 허용 API(03·24·52) 밖 호출 (D-61). */
    TERMS_AGREEMENT_REQUIRED(HttpStatus.FORBIDDEN, "서비스 이용약관에 먼저 동의해 주세요."),
    /** 유효 예약이 있어 비활성화·익명화·정비사 비활성화 불가 (D-56·D-57). */
    HAS_ACTIVE_RESERVATION(HttpStatus.CONFLICT, "유효한 예약이 있어 처리할 수 없습니다. 예약을 먼저 정리해 주세요."),
    /** 이력(정비 기록·예약(취소·노쇼 포함)·연락 기록)이 있어 고객 삭제 불가 — 비활성화를 쓴다 (D-56, 08 0.3, chagok-docs#282). */
    HAS_HISTORY(HttpStatus.CONFLICT, "정비 기록·예약·연락 기록이 있어 삭제할 수 없습니다. 비활성화를 사용해 주세요."),
    /** 보관 5년이 지나지 않아 익명화 불가 (D-56). */
    RETENTION_NOT_REACHED(HttpStatus.CONFLICT, "보관 기간 5년이 지나지 않아 익명화할 수 없습니다."),
    /** 비활성 정비사 계정 로그인(D-57), 비활성화 전에 받은 토큰으로 정비소 API 호출(D-62). 문구는 09 S-01. */
    ACCOUNT_INACTIVE(HttpStatus.FORBIDDEN, "사용할 수 없는 계정입니다. 사장에게 문의해 주세요."),

    // P2-E4 재고 (chagok-docs#335 계약 issuecomment-7396500191 확정값 1, 문구는 빈칸 확정 15 issuecomment-7397530498)
    /** 출고·폐기·반품·정비 사용으로 현재고가 0 아래가 됨. {@code details} = {@code { partId, available }}(available = 지금 현재고). 음수 재고는 허용하지 않는다. */
    INSUFFICIENT_STOCK(HttpStatus.CONFLICT, "재고가 부족합니다. 현재고를 확인해 주세요."),

    // D-97 보안 (08 0.3, chagok-docs#319)
    /** 01·02 로그인 시도 제한(계정 기준 연속 실패·접속 IP 기준 요청 수, 08 0.1). 계정이 있는지와 관계없이 같은 문구. {@code Retry-After} 헤더는 {@link TooManyRequestsException}. */
    LOGIN_TOO_MANY_ATTEMPTS(HttpStatus.TOO_MANY_REQUESTS, "로그인 시도가 너무 많습니다. 잠시 뒤 다시 시도해 주세요."),

    // P2-E1 (chagok-docs#335 E1 계약 3장 — 08 0.6 새 5번·0.3 표, chagok-docs#353에서 반영)
    /** 사업장 필수정보(6칸 + 7개 요일)를 아직 채우지 않은 정비소의 사장이 08 0.6 허용 API(03·67·68·69·70·73) 밖 호출. */
    SHOP_PROFILE_REQUIRED(HttpStatus.FORBIDDEN, "사업장 기본 정보와 운영시간을 먼저 입력해 주세요."),
    /** P2-E1 16·19: 운영시간이 설정된 정비소에서 영업시간 밖·정기 휴무·임시 휴무·휴게에 걸린 예약 일시. {@code details.reason}에 이유 4종. */
    OUTSIDE_BUSINESS_HOURS(HttpStatus.BAD_REQUEST, "운영시간이 아닌 일시입니다. 영업시간·휴무일을 확인해 주세요.");

    private final HttpStatus status;
    private final String message;

    ErrorCode(HttpStatus status, String message) {
        this.status = status;
        this.message = message;
    }

    public HttpStatus status() {
        return status;
    }

    public String message() {
        return message;
    }
}
