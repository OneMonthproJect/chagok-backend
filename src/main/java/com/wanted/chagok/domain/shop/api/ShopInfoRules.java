package com.wanted.chagok.domain.shop.api;

/**
 * 정비소 정보 칸(이름·연락처·사업자등록번호·주소)의 입력 규칙과 문구 (08 8.1 32, chagok-docs#301 54). 개설(32, {@code screen/admin})과
 * 정보 수정(54, {@code domain/shop})이 같은 값을 쓰도록 여기 한 곳에만 둔다. 어노테이션 속성에 쓰므로 모두 컴파일 시간 상수다.
 * 한 칸에는 문구 하나만 나가게 「필수」와 「형식」 정규식은 빈 값을 통과시킨다({@code ^$|}).
 */
public final class ShopInfoRules {

    public static final String REQUIRED = "필수 입력입니다.";

    /** 정비소 이름 1~50자 (07 3.2 {@code VARCHAR(50)}) */
    public static final int NAME_MAX = 50;
    public static final String NAME_SIZE = "1~50자로 입력해 주세요.";

    /** 정비소 연락처: 숫자·하이픈 9~20자 (06 고객 연락처와 같은 형식, 07 3.2 {@code VARCHAR(20)}) */
    public static final String PHONE_PATTERN = "^$|^[0-9-]{9,20}$";
    public static final String PHONE_FORMAT = "숫자와 하이픈만 9~20자로 입력해 주세요.";

    /** 사업자등록번호: 하이픈을 뺀 뒤 숫자 10자리(체크섬 없음, D-73). 저장은 하이픈을 뺀 숫자({@code Shop}) */
    public static final String BRN_PATTERN = "^$|^-*([0-9]-*){10}$";
    public static final String BRN_FORMAT = "사업자등록번호는 숫자 10자리로 입력해 주세요.";

    /** 정비소 주소 1~200자 (07 3.2 {@code VARCHAR(200)}) */
    public static final int ADDRESS_MAX = 200;
    public static final String ADDRESS_SIZE = "200자 이하로 입력해 주세요.";

    private ShopInfoRules() {
    }
}
