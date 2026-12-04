package com.wanted.chagok.global.audit;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.wanted.chagok.global.audit.AuditLog.Actor;
import com.wanted.chagok.global.audit.AuditLog.Event;
import com.wanted.chagok.global.audit.AuditLog.Result;
import com.wanted.chagok.global.auth.LoginAdmin;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.auth.StaffRole;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;

/**
 * 감사 로그 한 줄의 모양·값 정리·커밋 시점 (D-97 S2 계약 B장 ②·③·④·⑩, 확정본 ⓓ). DB 없이 로그를 붙잡아(ListAppender) 본다.
 * 이벤트별 호출 위치는 {@code AuditEventsDbTest}가 실제 요청으로 본다.
 */
class AuditLogTest {

    /** event result actor role shop target reason — 정확히 이 일곱 칸, 이 순서(계약 ③) */
    private static final Pattern LINE = Pattern.compile(
        "^event=[A-Z_]+ result=(OK|DENIED|FAILED) actor=\\S+ role=\\S+ shop=\\S+ target=\\S+ reason=\\S+$");

    private final Logger audit = (Logger) LoggerFactory.getLogger("chagok.audit");
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private Level oldLevel;

    @BeforeEach
    void capture() {
        oldLevel = audit.getLevel();
        audit.setLevel(Level.INFO);
        appender.start();
        audit.addAppender(appender);
    }

    @AfterEach
    void release() {
        audit.detachAppender(appender);
        audit.setLevel(oldLevel);
        SecurityContextHolder.clearContext();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private List<String> lines() {
        return appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    private static void login(Object principal) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal, "n/a", List.of()));
    }

    @Test
    @DisplayName("줄은 key=value 일곱 칸이 고정 순서로 한 줄이고 로거 이름은 chagok.audit이다")
    void lineHasSevenFieldsInOrder() {
        AuditLog.log(Event.LOGIN_FAILED, Result.FAILED, Actor.ANONYMOUS, AuditLog.staff(7), "LOGIN_FAILED");

        assertThat(appender.list).hasSize(1);
        assertThat(appender.list.get(0).getLoggerName()).isEqualTo("chagok.audit");
        assertThat(appender.list.get(0).getLevel()).isEqualTo(Level.INFO);
        assertThat(lines().get(0)).isEqualTo(
            "event=LOGIN_FAILED result=FAILED actor=anonymous role=- shop=- target=staff:7 reason=LOGIN_FAILED");
    }

    @Test
    @DisplayName("호출한 사람은 보안 컨텍스트에서 읽는다: 사장·정비사는 staff:{id}·역할·정비소, 서비스 관리자는 admin:{id}·ADMIN·shop -, 없으면 anonymous")
    void actorComesFromSecurityContext() {
        login(new LoginStaff(5, 3, StaffRole.MECHANIC));
        AuditLog.rejected(Event.ACCESS_DENIED, Result.DENIED, AuditLog.NONE, "FORBIDDEN");
        login(new LoginAdmin(9));
        AuditLog.rejected(Event.ACCESS_DENIED, Result.DENIED, AuditLog.NONE, "FORBIDDEN");
        SecurityContextHolder.clearContext();
        AuditLog.rejected(Event.ACCESS_DENIED, Result.DENIED, AuditLog.NONE, "FORBIDDEN");

        assertThat(lines()).containsExactly(
            "event=ACCESS_DENIED result=DENIED actor=staff:5 role=MECHANIC shop=3 target=- reason=FORBIDDEN",
            "event=ACCESS_DENIED result=DENIED actor=admin:9 role=ADMIN shop=- target=- reason=FORBIDDEN",
            "event=ACCESS_DENIED result=DENIED actor=anonymous role=- shop=- target=- reason=FORBIDDEN");
    }

    @Test
    @DisplayName("값에 개행·공백·제어문자·=·key=value를 넣어도 한 줄에 일곱 칸이다(값 정리는 이 한 곳)")
    void hostileValuesStayOnOneLine() {
        String hostile = "staff:1\r\nevent=LOGIN_SUCCESS result=OK actor=admin:1\u0000 x";
        AuditLog.log(Event.PASSWORD_RESET, Result.OK, new Actor("a\nb=c d", "OWNER\t", "3 4"), hostile, "x\ny");

        assertThat(appender.list).hasSize(1);
        String line = lines().get(0);
        assertThat(line).doesNotContain("\n", "\r", "\u0000", " ");
        assertThat(LINE.matcher(line).matches()).as(line).isTrue();
        assertThat(line.split(" ")).hasSize(7);
        assertThat(line).contains("event=PASSWORD_RESET ").doesNotContain("event=LOGIN_SUCCESS");
    }

    @Test
    @DisplayName("값은 64자까지만, 비어 있거나 null이면 -")
    void valuesAreCapped() {
        AuditLog.log(Event.SHOP_UPDATED, Result.OK, Actor.ANONYMOUS, "x".repeat(500), "");
        AuditLog.log(Event.SHOP_UPDATED, Result.OK, Actor.ANONYMOUS, null, "reason");

        assertThat(lines().get(0)).contains("target=" + "x".repeat(64) + " ").doesNotContain("x".repeat(65));
        assertThat(lines().get(0)).endsWith("reason=-");
        assertThat(lines().get(1)).contains("target=- ");
    }

    @Test
    @DisplayName("성공한 쓰기(ok)는 트랜잭션 안에서는 커밋 뒤에 남고, 롤백되면 OK 줄이 없다 (ⓓ)")
    void okLineWaitsForCommitAndVanishesOnRollback() {
        login(new LoginStaff(5, 3, StaffRole.OWNER));
        TransactionSynchronizationManager.initSynchronization();
        AuditLog.ok(Event.STAFF_CREATED, AuditLog.staff(11));
        assertThat(lines()).as("커밋 전에는 아직").isEmpty();

        TransactionSynchronizationUtils.triggerAfterCommit();
        assertThat(lines()).containsExactly(
            "event=STAFF_CREATED result=OK actor=staff:5 role=OWNER shop=3 target=staff:11 reason=-");

        appender.list.clear();
        TransactionSynchronizationManager.clearSynchronization();
        TransactionSynchronizationManager.initSynchronization();
        AuditLog.ok(Event.STAFF_CREATED, AuditLog.staff(12));
        TransactionSynchronizationUtils.invokeAfterCompletion(TransactionSynchronizationManager.getSynchronizations(),
            TransactionSynchronization.STATUS_ROLLED_BACK);
        assertThat(lines()).as("롤백이면 OK 줄 없음").isEmpty();
    }

    @Test
    @DisplayName("거절·로그인 줄은 트랜잭션이 열려 있어도 바로 남는다(읽기 전용 서비스가 예외로 롤백돼도 사라지지 않게)")
    void rejectedLinesAreImmediate() {
        TransactionSynchronizationManager.initSynchronization();

        AuditLog.rejected(Event.STATUS_BLOCKED, Result.DENIED, AuditLog.NONE, "ACCOUNT_INACTIVE");
        AuditLog.log(Event.LOGIN_FAILED, Result.FAILED, Actor.ANONYMOUS, AuditLog.NONE, "LOGIN_FAILED");

        assertThat(lines()).hasSize(2);
    }

    @Test
    @DisplayName("계약의 이벤트는 16개다")
    void sixteenEvents() {
        assertThat(Event.values()).hasSize(16);
    }
}
