package com.wanted.chagok.domain.shop.service;

import static com.wanted.chagok.domain.shop.api.ShopInfoRules.BRN_TAKEN;

import com.wanted.chagok.domain.shop.entity.Shop;
import com.wanted.chagok.domain.shop.repository.ShopRepository;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import com.wanted.chagok.global.response.ApiResponse.FieldErrorDetail;
import java.util.List;
import org.springframework.dao.DataIntegrityViolationException;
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
 * <p>앱 검사는 다른 정비소 행을 잠그지 않아, 두 요청이 같은 번호를 동시에 저장하면 둘 다 통과할 수 있다. 그 경합은 DB UNIQUE
 * ({@code uk_shop_brn_key}, V10 — 07 3.2)가 막고, {@link #saveOrConflict}·{@link #flushOrConflict}가 그 위반(MySQL 1062)을 같은
 * 409 {@code CONFLICT} + {@code fieldErrors} {@code brn}으로 바꾼다. 다른 제약 위반은 그대로 던진다(08 0.3 M1 결정 A).
 */
@Component
class BrnDuplicateCheck {

    private static final String BRN_UNIQUE = "uk_shop_brn_key";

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

    /** 새 정비소(32): 저장하고 바로 내보내(flush) DB UNIQUE 위반을 이 자리에서 409로 바꾼다. */
    Shop saveOrConflict(Shop shop) {
        try {
            Shop saved = shopRepository.save(shop);
            shopRepository.flush();
            return saved;
        } catch (DataIntegrityViolationException e) {
            throw translate(e);
        }
    }

    /** 이미 있는 정비소(54·68): 바뀐 칸을 바로 내보내(flush) DB UNIQUE 위반을 이 자리에서 409로 바꾼다. 커밋 때 터지면 서비스 밖이라 못 바꾼다. */
    void flushOrConflict() {
        try {
            shopRepository.flush();
        } catch (DataIntegrityViolationException e) {
            throw translate(e);
        }
    }

    /** 사업자등록번호 UNIQUE 위반만 409다. 다른 제약 위반은 번호 중복이 아니므로 그대로 던진다. */
    private static RuntimeException translate(DataIntegrityViolationException e) {
        for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
            String message = t.getMessage();
            if (message != null && message.contains(BRN_UNIQUE)) {
                return taken();
            }
        }
        return e;
    }

    private static BusinessException taken() {
        return new BusinessException(ErrorCode.CONFLICT, List.of(new FieldErrorDetail("brn", BRN_TAKEN)), null, null);
    }
}
