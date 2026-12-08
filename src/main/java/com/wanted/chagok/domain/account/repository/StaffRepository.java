package com.wanted.chagok.domain.account.repository;

import com.wanted.chagok.domain.account.entity.Staff;
import com.wanted.chagok.global.auth.StaffRole;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface StaffRepository extends JpaRepository<Staff, Long> {

    /** 로그인용. 아이디는 전체에서 유일하다 (07 3.3 uk_staff_login_id). */
    Optional<Staff> findByLoginId(String loginId);

    /**
     * 로그인 시도 제한(D-97, 08 0.1)의 없는 아이디 키. 받은 값을 {@code login_id} 비교 콜레이션 {@code utf8mb4_0900_ai_ci}(07 6.1)의
     * 비교 키({@code WEIGHT_STRING})로 바꾼다. {@link #findByLoginId}가 같은 아이디로 찾는 값(대소문자·악센트·전각·제로폭 문자·{@code ß}={@code ss} 등)은
     * 모두 같은 키가 된다. 컬럼 콜레이션이 바뀌면 {@code AuthServiceDbTest}가 실패한다.
     */
    @Query(value = "SELECT HEX(WEIGHT_STRING(CONVERT(:loginId USING utf8mb4) COLLATE utf8mb4_0900_ai_ci))", nativeQuery = true)
    String collationKeyOf(@Param("loginId") String loginId);

    /**
     * 계정 상태 확인용(08 0.6, 요청마다 한 번): 직원 한 행과 그 직원 정비소의 {@code termsVersion} 동의 기록 유무를 <b>한 쿼리</b>로 읽는다
     * (chagok-backend#269 — 사장 요청 3 → 2쿼리). 동의 기록은 토큰이 아니라 {@code staff.shop_id}로 찾는다(격리, chagok-docs#323 ⓕ). 캐시 없음.
     */
    @Query("""
        select new com.wanted.chagok.domain.account.repository.StaffTermsRow(s,
            case when exists (select t.id from TermsAgreement t where t.shopId = s.shopId and t.termsVersion = :termsVersion)
                 then true else false end)
        from Staff s
        where s.id = :staffId
        """)
    Optional<StaffTermsRow> findWithTermsAgreed(@Param("staffId") Long staffId, @Param("termsVersion") String termsVersion);

    /** 내 계정용. 정비소 데이터는 토큰의 shopId 조건과 함께만 조회한다 (CONVENTIONS 5장, 07 I-3). */
    Optional<Staff> findByIdAndShopId(Long id, Long shopId);

    /** 이름 일괄 조회용(account.api). 다른 정비소 staff는 shopId 조건으로 빠진다 (07 I-3). */
    List<Staff> findByShopIdAndIdIn(Long shopId, Collection<Long> ids);

    /** 담당 후보·colorIndex용(API 36). 그 정비소 직원 전체를 id 순으로. 다른 정비소는 shopId 조건으로 빠진다 (07 I-3). */
    List<Staff> findByShopIdOrderByIdAsc(Long shopId);

    /** API 26: 신규 아이디 중복 확인. 아이디는 정비소와 관계없이 전체에서 유일하다(uk_staff_login_id, 07 3.3). */
    boolean existsByLoginId(String loginId);

    /** API 25: 그 정비소의 활성 계정(사장·정비사)을 id 순으로. 다른 정비소는 shopId 조건으로 빠진다 (07 I-3). */
    List<Staff> findByShopIdAndActiveTrueOrderByIdAsc(Long shopId);

    /** API 35: 그 정비소의 사장 계정(정비소마다 사장은 한 명). 정비소 데이터이므로 shopId 조건과 함께만 조회한다 (07 I-3). */
    Optional<Staff> findFirstByShopIdAndRoleOrderByIdAsc(Long shopId, StaffRole role);

    /** 예약 담당 잠금용(account.api {@code lockForAssignment}, D-88). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Staff> findForUpdateByIdAndShopId(Long id, Long shopId);

    /** 담당 확인용: 잠금 읽기로 지금의 active 값만 읽는다(엔티티를 거치지 않아 영속성 컨텍스트의 오래된 값을 보지 않는다). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s.active from Staff s where s.id = :id and s.shopId = :shopId")
    Optional<Boolean> findActiveForUpdate(@Param("id") Long id, @Param("shopId") Long shopId);
}
