package com.wanted.chagok.domain.account.repository;

import com.wanted.chagok.domain.account.entity.TermsAgreement;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** 약관 동의 기록 (07 4.4). 정비소 데이터이므로 모든 조회에 {@code shopId} 조건이 들어간다 (CONVENTIONS 4장, 07 I-3). */
public interface TermsAgreementRepository extends JpaRepository<TermsAgreement, Long> {

    /** 그 정비소가 그 약관 버전에 동의했는가 — 계정 상태 확인(0.6 4번)과 03 응답이 같은 질문을 한다. */
    boolean existsByShopIdAndTermsVersion(Long shopId, String termsVersion);

    /** 같은 버전 재요청이면 새로 만들지 않고 기존 기록을 돌려준다 (08 52, uk_terms_agreement_shop_id_terms_version). */
    Optional<TermsAgreement> findByShopIdAndTermsVersion(Long shopId, String termsVersion);
}
