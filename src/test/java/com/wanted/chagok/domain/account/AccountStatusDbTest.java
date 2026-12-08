package com.wanted.chagok.domain.account;

import static org.assertj.core.api.Assertions.assertThat;

import com.wanted.chagok.domain.account.repository.StaffRepository;
import com.wanted.chagok.domain.account.service.AccountStatusService;
import com.wanted.chagok.domain.account.service.TermsPolicy;
import com.wanted.chagok.global.auth.AccountStatus;
import com.wanted.chagok.global.auth.TestShopProfile;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.LocalDateTime;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * 요청마다의 계정 상태 확인(08 0.6)을 실제 표로 본다 — 직원 행과 약관 동의 유무를 한 쿼리({@code StaffRepository.findWithTermsAgreed},
 * chagok-backend#269)로 읽어도 판정이 전과 같은지: 사장 약관(현재 버전만, 자기 정비소만), 정비사, 비활성, 정지, 없는 직원.
 * 01·03 응답의 {@code termsAgreementRequired(Staff)}와 같은 답인지도 본다. MySQL 필요({@code ./gradlew dbTest}), 자료는 롤백한다.
 */
@Tag("db")
@SpringBootTest
@Transactional
class AccountStatusDbTest {

    @Autowired
    private AccountStatusService service;

    @Autowired
    private StaffRepository staffRepository;

    @Autowired
    private TermsPolicy termsPolicy;

    @Autowired
    private JdbcTemplate jdbc;

    @PersistenceContext
    private EntityManager em;

    private final String suffix = UUID.randomUUID().toString().substring(0, 8);

    private long shopA;
    private long shopB;
    private long ownerA;
    private long mechanicA;
    private long ownerB;

    @BeforeEach
    void data() {
        shopA = insertShop("상태A" + suffix);
        shopB = insertShop("상태B" + suffix);
        ownerA = insertStaff(shopA, "st_oa_" + suffix, "OWNER");
        mechanicA = insertStaff(shopA, "st_ma_" + suffix, "MECHANIC");
        ownerB = insertStaff(shopB, "st_ob_" + suffix, "OWNER");
        TestShopProfile.complete(jdbc, shopA);
        TestShopProfile.complete(jdbc, shopB);
    }

    @Test
    @DisplayName("사장: 동의 기록 없음·이전 버전만·다른 정비소의 현재 버전 동의 → TERMS_AGREEMENT_REQUIRED, 자기 정비소 현재 버전 → OK")
    void ownerTerms() {
        assertOwnerA(AccountStatus.TERMS_AGREEMENT_REQUIRED);

        agree(shopA, ownerA, "2000-01-01");
        assertOwnerA(AccountStatus.TERMS_AGREEMENT_REQUIRED);

        agree(shopB, ownerB, termsPolicy.currentVersion()); // 격리: 다른 정비소의 동의는 세지 않는다
        assertOwnerA(AccountStatus.TERMS_AGREEMENT_REQUIRED);
        assertThat(service.read(ownerB)).isEqualTo(AccountStatus.OK);

        agree(shopA, ownerA, termsPolicy.currentVersion());
        assertOwnerA(AccountStatus.OK);
    }

    @Test
    @DisplayName("정비사는 동의 기록이 없어도 OK, 비활성이면 INACTIVE")
    void mechanic() {
        assertThat(service.read(mechanicA)).isEqualTo(AccountStatus.OK);
        update("UPDATE staff SET active = FALSE WHERE id = ?", mechanicA);
        assertThat(service.read(mechanicA)).isEqualTo(AccountStatus.INACTIVE);
    }

    @Test
    @DisplayName("정비소 정지는 동의해도 SHOP_SUSPENDED, 임시 비밀번호는 약관보다 먼저, 없는 직원은 NOT_FOUND")
    void suspendedPasswordMissing() {
        agree(shopA, ownerA, termsPolicy.currentVersion());
        update("UPDATE staff SET password_change_required = TRUE WHERE id = ?", ownerA);
        assertThat(service.read(ownerA)).isEqualTo(AccountStatus.PASSWORD_CHANGE_REQUIRED);

        update("UPDATE shop SET status = 'SUSPENDED' WHERE id = ?", shopA);
        assertThat(service.read(ownerA)).isEqualTo(AccountStatus.SHOP_SUSPENDED);
        assertThat(service.read(mechanicA)).isEqualTo(AccountStatus.SHOP_SUSPENDED);

        long missing = jdbc.queryForObject("SELECT COALESCE(MAX(id), 0) + 1000 FROM staff", Long.class);
        assertThat(service.read(missing)).isEqualTo(AccountStatus.NOT_FOUND);
    }

    /** read(한 쿼리)의 약관 판정이 01·03 응답이 쓰는 termsAgreementRequired(Staff)와 같은지 */
    private void assertOwnerA(AccountStatus expected) {
        assertThat(service.read(ownerA)).isEqualTo(expected);
        boolean required = service.termsAgreementRequired(staffRepository.findById(ownerA).orElseThrow());
        assertThat(required).isEqualTo(expected == AccountStatus.TERMS_AGREEMENT_REQUIRED);
    }

    private void agree(long shopId, long staffId, String version) {
        update("INSERT INTO terms_agreement (shop_id, staff_id, terms_version, accepted_at, created_at) VALUES (?, ?, ?, NOW(), NOW())",
            shopId, staffId, version);
    }

    /** JDBC로 바꾼 뒤 영속성 컨텍스트를 비워 다음 판정이 DB의 지금 값을 읽게 한다(요청마다 새 컨텍스트인 운영과 같게). */
    private void update(String sql, Object... args) {
        jdbc.update(sql, args);
        em.clear();
    }

    private long insertShop(String name) {
        jdbc.update("INSERT INTO shop (name, phone, created_at) VALUES (?, ?, ?)", name, "02-000-0000", LocalDateTime.now());
        return lastInsertId();
    }

    private long insertStaff(long shopId, String loginId, String role) {
        jdbc.update("INSERT INTO staff (shop_id, login_id, password_hash, name, role, created_at) VALUES (?, ?, ?, ?, ?, ?)",
            shopId, loginId, "x", "직원", role, LocalDateTime.now());
        return lastInsertId();
    }

    private long lastInsertId() {
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }
}
