package com.wanted.chagok.global.audit;

import com.wanted.chagok.global.auth.LoginAdmin;
import com.wanted.chagok.global.auth.LoginStaff;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 구조화 보안 감사 로그 (D-97 S2, chagok-docs#323 계약 B장·확정본). 로그인·권한 거부·비밀번호·정지 같은 보안 사건에 <b>누가 무엇을 했는지</b>를
 * 전용 로거 {@code chagok.audit}에 INFO 한 줄 {@code key=value}로 남긴다. DB·화면은 없다(보관·열람은 배포 때 정한다, D-87).
 *
 * <p>줄 모양(필드 순서 고정): {@code event result actor role shop target reason}. 요청 ID는 {@code logging.pattern.level}이 붙인다.
 * 값은 id와 코드만 쓴다 — 비밀번호·임시 비밀번호·토큰·{@code loginId}·이름·연락처·메모·본문·쿼리스트링·IP를 값으로 넘기지 않는다(POL-46).
 * 값 정리(제어문자·공백·{@code =} 제거, 64자 상한)는 {@link #clean}에서만 해서 어떤 값이 와도 한 줄에 필드 일곱 개다.
 *
 * <p>커밋 시점(ⓓ): 성공한 쓰기({@link #ok})는 트랜잭션 안에서 불리면 {@code afterCommit}에 등록해서, 롤백되면 {@code OK} 줄이 없다.
 * 거부·실패·로그인({@link #rejected}·{@link #log})은 바로 남긴다.
 *
 * <p>호출한 사람({@code actor}·{@code role}·{@code shop})은 보안 컨텍스트의 {@link LoginStaff}·{@link LoginAdmin}에서 읽는다. 서비스 메서드가
 * 계정 id를 받지 않아도 되고, 인증 전(로그인)은 값을 직접 넘긴다. {@code global}은 domain을 모르므로 대상({@code target})은 호출하는 쪽이
 * {@link #staff}·{@link #shop}·{@link #customer}·{@link #admin}으로 만든 문자열을 넘긴다.
 */
public final class AuditLog {

    private static final Logger AUDIT = LoggerFactory.getLogger("chagok.audit");

    /** 값이 없을 때 */
    public static final String NONE = "-";

    static final int MAX_VALUE_LENGTH = 64;

    /** 계약의 이벤트 16개. 이 밖의 이벤트는 만들지 않는다(401 만료·IP 한도 429·온보딩 403은 일부러 뺐다). */
    public enum Event {
        LOGIN_SUCCESS, LOGIN_FAILED, LOGIN_LOCKED, STATUS_BLOCKED, ACCESS_DENIED,
        PASSWORD_CHANGED, PASSWORD_RESET, TERMS_AGREED,
        STAFF_CREATED, STAFF_DEACTIVATED,
        SHOP_CREATED, SHOP_SUSPENDED, SHOP_RESUMED, SHOP_UPDATED,
        CUSTOMER_ANONYMIZED, CUSTOMER_DELETED
    }

    public enum Result { OK, DENIED, FAILED }

    private AuditLog() {
    }

    public static String staff(long id) {
        return "staff:" + id;
    }

    public static String admin(long id) {
        return "admin:" + id;
    }

    public static String shop(long id) {
        return "shop:" + id;
    }

    public static String customer(long id) {
        return "customer:" + id;
    }

    /**
     * 성공한 쓰기: 호출한 사람은 보안 컨텍스트에서 읽고 {@code reason}은 없다. 트랜잭션 안에서 불리면 <b>커밋 뒤</b>에 남기므로(ⓓ) 롤백되면
     * 줄이 없다. 서비스 메서드의 마지막에서, 변경이 모두 끝난 뒤에 부른다.
     */
    public static void ok(Event event, String target) {
        String line = line(event, Result.OK, currentActor(), target, NONE);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    AUDIT.info(line);
                }
            });
            return;
        }
        AUDIT.info(line);
    }

    /**
     * 거부·실패: 호출한 사람은 보안 컨텍스트에서 읽는다(인증 전이면 {@code anonymous}). <b>바로</b> 남긴다 — 이 줄을 남긴 뒤 예외를 던지면
     * 호출한 트랜잭션이 롤백되므로(예: 읽기 전용 {@code AuthService}) 커밋을 기다리면 줄이 사라진다.
     */
    public static void rejected(Event event, Result result, String target, String reason) {
        AUDIT.info(line(event, result, currentActor(), target, reason));
    }

    /** 호출한 사람을 직접 넘기는 쪽(로그인 등 인증 전, 또는 계정 값을 이미 아는 곳). {@link #rejected}처럼 바로 남긴다. */
    public static void log(Event event, Result result, Actor actor, String target, String reason) {
        AUDIT.info(line(event, result, actor, target, reason));
    }

    /** 로그에 남는 호출한 사람. 값은 {@link #staff}·{@link #admin} 같은 id 문자열과 역할 이름뿐이다. */
    public record Actor(String actor, String role, String shop) {

        public static final Actor ANONYMOUS = new Actor("anonymous", NONE, NONE);

        public static Actor staff(long staffId, String role, long shopId) {
            return new Actor(AuditLog.staff(staffId), role, String.valueOf(shopId));
        }

        public static Actor admin(long adminId) {
            return new Actor(AuditLog.admin(adminId), "ADMIN", NONE);
        }
    }

    static String line(Event event, Result result, Actor actor, String target, String reason) {
        return "event=" + event.name()
            + " result=" + result.name()
            + " actor=" + clean(actor.actor())
            + " role=" + clean(actor.role())
            + " shop=" + clean(actor.shop())
            + " target=" + clean(target)
            + " reason=" + clean(reason);
    }

    private static Actor currentActor() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        Object principal = authentication == null ? null : authentication.getPrincipal();
        if (principal instanceof LoginStaff staff) {
            return Actor.staff(staff.staffId(), staff.role().name(), staff.shopId());
        }
        if (principal instanceof LoginAdmin admin) {
            return Actor.admin(admin.adminId());
        }
        return Actor.ANONYMOUS;
    }

    /**
     * 제어문자·공백·{@code =}를 지우고 64자까지만 남긴다. 값에 개행이나 {@code key=value}를 넣어도 한 줄에 필드 일곱 개를 넘지 않게 하는
     * 유일한 곳이다. 비어 있으면 {@link #NONE}.
     */
    static String clean(String value) {
        if (value == null) {
            return NONE;
        }
        StringBuilder out = new StringBuilder(Math.min(value.length(), MAX_VALUE_LENGTH));
        for (int i = 0; i < value.length() && out.length() < MAX_VALUE_LENGTH; i++) {
            char c = value.charAt(i);
            if (Character.isISOControl(c) || Character.isWhitespace(c) || Character.isSpaceChar(c) || c == '=' || c == ' ' || c == ' ') {
                continue;
            }
            out.append(c);
        }
        return out.isEmpty() ? NONE : out.toString();
    }
}
