package com.wanted.chagok.global.web;

import org.hibernate.resource.jdbc.spi.StatementInspector;

/**
 * 요청 하나가 DB에 보낸 SQL 문장 수를 센다 (#298). Hibernate가 문장을 준비할 때마다 {@link #inspect}가 불린다.
 * {@link RequestIdFilter}가 요청 시작에 {@link #begin}, 끝에 {@link #end}를 불러 요청 끝 로그 한 줄에 {@code sql=N}을 붙인다.
 *
 * <ul>
 *   <li>스레드마다 따로 센다(요청 하나 = 서블릿 스레드 하나). 요청 밖(기동·테스트)의 문장은 세지 않는다</li>
 *   <li>SQL 문장 내용은 기록하지 않고 개수만 센다 — 검색어·연락처가 로그에 남지 않게 한다(05 POL-38)</li>
 *   <li>문장을 바꾸지 않고 그대로 돌려준다</li>
 * </ul>
 * LIMIT: Hibernate(JPA)가 보낸 문장만 센다. JdbcTemplate 등 Hibernate를 거치지 않는 문장은 {@code sql=N}에 들어가지 않는다.
 */
public final class SqlStatementCounter implements StatementInspector {

    private static final ThreadLocal<int[]> COUNT = new ThreadLocal<>();

    /** 이 스레드에서 세기 시작(0부터). */
    public static void begin() {
        COUNT.set(new int[1]);
    }

    /** 이 스레드의 개수를 돌려주고 지운다. 시작하지 않았으면 -1. */
    public static int end() {
        int[] count = COUNT.get();
        COUNT.remove();
        return count == null ? -1 : count[0];
    }

    @Override
    public String inspect(String sql) {
        int[] count = COUNT.get();
        if (count != null) {
            count[0]++;
        }
        return sql;
    }
}
