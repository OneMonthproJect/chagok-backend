package com.wanted.chagok.domain.shop.service;

import static com.wanted.chagok.domain.shop.api.ShopInfoRules.BRN_TAKEN;

import com.wanted.chagok.domain.shop.entity.Shop;
import com.wanted.chagok.domain.shop.repository.ShopRepository;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.global.response.ApiResponse.FieldErrorDetail;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * 사업자등록번호 중복 금지 (D-104, chagok-docs#349 PM 결정, D-73 「UNIQUE 없음」 변경). 관리자 32(개설)·54(수정)와 사장 68(사업장정보)이
 * 이 한 곳만 부른다. 다른 정비소에 같은 번호가 있으면 409 {@code CONFLICT} + {@code fieldErrors} {@code brn}(08 0.2 — 32의 사장 아이디 중복
 * {@code CONFLICT}와 구분). 응답에 그 번호를 가진 정비소의 id·이름은 싣지 않는다.
 *
 * <ul>
 *   <li>숫자로 비교한다(하이픈·공백 제거 — 저장 형식과 같음).
 *   <li>빈 값 {@code ''}(V2 이전 정비소)은 중복으로 보지 않는다. 32·54·68은 빈 값을 400으로 먼저 막으므로 실제로는 비교 대상 쪽의 빈 값이다.
 *   <li>자기 정비소의 지금 번호를 그대로 두는 저장은 묻지 않고 통과한다(이미 같은 번호가 둘 있던 정비소도 다른 칸은 고칠 수 있게).
 * </ul>
 *
 * <p>LIMIT: 앱 검사다. DB UNIQUE가 없고 다른 정비소 행을 잠그지 않아, 두 요청이 같은 번호를 동시에 저장하면 둘 다 통과할 수 있다
 * (M4 동결 전 DB 변경에 넣지 않음 — 07 3.2 알려진 한계, DB 담당 인계는 chagok-docs#349).
 */
@Component
class BrnDuplicateCheck {

    private final ShopRepository shopRepository;

    BrnDuplicateCheck(ShopRepository shopRepository) {
        this.shopRepository = shopRepository;
    }

    /** 새 정비소(32): 모든 정비소와 비교한다. */
    void checkNew(String brn) {
        String digits = Shop.digitsOnly(brn);
        if (!digits.isEmpty() && shopRepository.existsByBrn(digits)) {
            throw taken();
        }
    }

    /** 이미 있는 정비소(54·68): 지금 번호를 그대로 두면 통과, 바꾸면 자기 정비소를 뺀 다른 정비소와 비교한다. */
    void checkChange(Shop shop, String brn) {
        String digits = Shop.digitsOnly(brn);
        if (digits.isEmpty() || digits.equals(Shop.digitsOnly(shop.getBrn()))) {
            return;
        }
        if (shopRepository.existsByBrnAndIdNot(digits, shop.getId())) {
            throw taken();
        }
    }

    private static BusinessException taken() {
        return new BusinessException(ErrorCode.CONFLICT, List.of(new FieldErrorDetail("brn", BRN_TAKEN)), null, null);
    }
}
