package com.wanted.chagok.domain.account.repository;

import com.wanted.chagok.domain.account.entity.PlatformAdmin;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PlatformAdminRepository extends JpaRepository<PlatformAdmin, Long> {

    /** 서비스 관리자 로그인용. 아이디는 유일하다 (07 3.1 uk_platform_admin_login_id). */
    Optional<PlatformAdmin> findByLoginId(String loginId);

    /** 02의 없는 아이디 키. {@link StaffRepository#collationKeyOf}와 같다({@code platform_admin.login_id}도 {@code utf8mb4_0900_ai_ci}, 07 6.1). */
    @Query(value = "SELECT HEX(WEIGHT_STRING(CONVERT(:loginId USING utf8mb4) COLLATE utf8mb4_0900_ai_ci))", nativeQuery = true)
    String collationKeyOf(@Param("loginId") String loginId);
}
