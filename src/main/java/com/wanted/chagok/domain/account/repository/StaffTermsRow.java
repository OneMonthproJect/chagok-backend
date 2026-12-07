package com.wanted.chagok.domain.account.repository;

import com.wanted.chagok.domain.account.entity.Staff;

/**
 * 계정 상태 확인(08 0.6) 한 번에 필요한 account 도메인 값: 직원 한 행과 그 정비소의 지정 약관 버전 동의 여부 (chagok-backend#269).
 * {@link StaffRepository#findWithTermsAgreed}가 한 쿼리로 채운다. 정비소 행(정지·사업장정보)은 {@code shop.api}로 따로 읽는다(도메인 경계).
 *
 * @param staff       직원 행
 * @param termsAgreed 그 직원의 정비소({@code staff.shop_id})에 지정 버전 동의 기록이 있는가 — 정비사도 채워지지만 판정에 쓰는 것은 사장뿐(D-61)
 */
public record StaffTermsRow(Staff staff, boolean termsAgreed) {
}
