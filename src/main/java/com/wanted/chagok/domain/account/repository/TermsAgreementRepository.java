package com.wanted.chagok.domain.account.repository;

import com.wanted.chagok.domain.account.entity.TermsAgreement;
import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 약관 동의 기록 (07 4.4). 정비소 데이터이므로 모든 조회에 {@code shopId} 조건이 들어간다 (CONVENTIONS 4장, 07 I-3). */
public interface TermsAgreementRepository extends JpaRepository<TermsAgreement, Long> {

    /** 그 정비소가 그 약관 버전에 동의했는가 — 계정 상태 확인(0.6 4번)과 03 응답이 같은 질문을 한다. */
    boolean existsByShopIdAndTermsVersion(Long shopId, String termsVersion);

    /** 같은 버전 재요청이면 새로 만들지 않고 기존 기록을 돌려준다 (08 52, uk_terms_agreement_shop_id_terms_version). */
    Optional<TermsAgreement> findByShopIdAndTermsVersion(Long shopId, String termsVersion);

    /**
     * 없으면 넣고 있으면 건너뛴다. 영향 행 수가 1이면 새로 기록한 것, 0이면 같은 정비소·버전이 이미 있다(동시 요청 포함, #277).
     * 유니크 위반을 예외로 받으면 같은 트랜잭션이 rollback-only가 되고 일반 읽기는 낡은 스냅샷을 봐서 기존 기록을 다시 못 읽으므로
     * 예외 없이 끝나는 이 쿼리를 쓴다. {@code created_at}은 네이티브라 감사 리스너가 못 채워 같은 시각을 직접 넣는다.
     */
    @Modifying
    @Query(value = "INSERT IGNORE INTO terms_agreement (shop_id, staff_id, terms_version, accepted_at, created_at) "
        + "VALUES (:shopId, :staffId, :termsVersion, :at, :at)", nativeQuery = true)
    int insertIfAbsent(@Param("shopId") long shopId, @Param("staffId") long staffId,
                       @Param("termsVersion") String termsVersion, @Param("at") LocalDateTime at);

    /** 잠금 읽기: 다른 트랜잭션이 방금 커밋한 행도 본다(일반 읽기는 이 트랜잭션의 첫 읽기 시점 스냅샷에 묶인다). */
    @Query(value = "SELECT * FROM terms_agreement WHERE shop_id = :shopId AND terms_version = :termsVersion FOR SHARE",
        nativeQuery = true)
    Optional<TermsAgreement> findLockedByShopIdAndTermsVersion(@Param("shopId") long shopId,
                                                              @Param("termsVersion") String termsVersion);
}
