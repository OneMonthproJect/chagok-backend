package com.wanted.chagok.domain.shop.api;

/**
 * 정비소 정보 칸(이름·연락처·사업자등록번호·주소)의 입력 규칙과 문구 (08 8.1 32, chagok-docs#301 54). 개설(32, {@code screen/admin})과
 * 정보 수정(54, {@code domain/shop})이 같은 값을 쓰도록 여기 한 곳에만 둔다. 어노테이션 속성에 쓰므로 모두 컴파일 시간 상수다.
 * 인터페이스 상수(암묵적으로 public static final)로 둔다 — api 패키지에는 interface·record·enum만 둔다(CONVENTIONS 2장).
 * 한 칸에는 문구 하나만 나가게 「필수」와 「형식」 정규식은 빈 값을 통과시킨다({@code ^$|}).
 */
public interface ShopInfoRules {

    String REQUIRED = "필수 입력입니다.";

    /** 정비소 이름 1~50자 (07 3.2 {@code VARCHAR(50)}) */
    int NAME_MAX = 50;
    String NAME_SIZE = "1~50자로 입력해 주세요.";

    /** 정비소 연락처: 숫자·하이픈 9~20자 (06 고객 연락처와 같은 형식, 07 3.2 {@code VARCHAR(20)}) */
    String PHONE_PATTERN = "^$|^[0-9-]{9,20}$";
    String PHONE_FORMAT = "숫자와 하이픈만 9~20자로 입력해 주세요.";

    /** 사업자등록번호: 하이픈을 뺀 뒤 숫자 10자리(체크섬 없음, D-73). 저장은 하이픈을 뺀 숫자({@code Shop}) */
    String BRN_PATTERN = "^$|^-*([0-9]-*){10}$";
    String BRN_FORMAT = "사업자등록번호는 숫자 10자리로 입력해 주세요.";
    /** 다른 정비소에 같은 번호(D-104, 32·54·68 409 {@code CONFLICT}의 {@code fieldErrors} {@code brn}) */
    String BRN_TAKEN = "다른 정비소에 등록된 사업자등록번호입니다.";

    /** 정비소 주소 1~200자 (07 3.2 {@code VARCHAR(200)}) */
    int ADDRESS_MAX = 200;
    String ADDRESS_SIZE = "200자 이하로 입력해 주세요.";
    /** 대표자 성명 1~30자 (P2-E1 68, V8 {@code shop.owner_name VARCHAR(30)}) */
    int OWNER_NAME_MAX = 30;
    String OWNER_NAME_SIZE = "대표자 성명은 30자 이하로 입력해 주세요.";
}
