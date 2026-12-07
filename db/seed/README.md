# 시연 시드 (`db/seed/`)

시연·발표용 데이터다. **시연 전용 DB에만** 넣는다. 서버가 자동으로 넣지 않는다(이 폴더는 classpath 밖이라 Flyway·Spring이 읽지 않는다).

| 파일 | 내용 |
|---|---|
| `demo_seed.sql` | 시연 데이터. 07 7장 시드 구성대로 채움 (chagok-backend#9 V1, chagok-backend#94 V2 반영). E1 사업장 필수정보·운영시간 7행 포함(chagok-backend#232). 07이 바뀌면 DB 담당자가 같이 고친다. 적용 확인은 CI db-test의 `DemoSeedTest`·`DemoSeedBoostTest`(트랜잭션 롤백) |
| `run-demo-seed.sh` | 안전 검사 후 `demo_seed.sql`을 실행하는 스크립트 |

## 규칙

1. 시연 DB 이름은 💡 `chagok_demo`로 고정한다. 개발 DB(`chagok`)·운영 DB와 같은 DB를 쓰지 않는다.
2. `demo_seed.sql`을 `mysql`로 직접 실행하지 않는다. 반드시 `run-demo-seed.sh`로 실행한다. 스크립트가 다음을 확인하고 하나라도 어긋나면 **실행을 거부**한다.
   - 접속한 DB 이름이 `DEMO_DB_NAME`(기본 `chagok_demo`)과 같다
   - Flyway가 적용된 DB다(`flyway_schema_history` 테이블이 있다)
   - `shop` 테이블이 비어 있다(이미 데이터가 있는 DB에 덮어쓰지 않는다)
3. 시드 SQL은 `DELETE`·`TRUNCATE`·`DROP`을 쓰지 않는다. 다시 넣고 싶으면 시연 DB를 지우고 새로 만든다(아래 순서).
4. 날짜는 오늘 기준 상대값(`@today - INTERVAL …`)으로 쓴다. 오늘(`@today`)은 서울 날짜 `DATE(CONVERT_TZ(UTC_TIMESTAMP(), '+00:00', '+09:00'))`이고, MySQL 세션 시간대를 따르는 `CURDATE()`는 쓰지 않는다(07 7장, chagok-docs#110·#114). 기대값은 `chagok-docs/docs/07` 7장.
5. 시연 계정(사장·정비사·관리자)의 비밀번호는 `1234`이고 BCrypt 해시로 넣는다. 첫 로그인 비밀번호 변경을 강제하지 않는다(`password_change_required = false`). 이 계정은 시연 DB에만 있고, 운영 코드·마이그레이션에는 넣지 않는다.
6. 테이블·컬럼은 만들지 않는다. 구조는 Flyway 마이그레이션만 만든다.

## 시연 DB 준비 순서 (DB 담당자)

```bash
# 1) 시연 DB를 새로 만든다 (기존 시연 DB가 있으면 지우고) — DB 담당자 권한
mysql -u root -p -e "DROP DATABASE IF EXISTS chagok_demo; CREATE DATABASE chagok_demo CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;"

# 2) 서버를 시연 DB로 한 번 띄워 Flyway 마이그레이션을 적용한다 (.env의 DB_URL을 .../chagok_demo로)
./gradlew bootRun     # 뜬 것을 확인하고 끈다

# 3) 시드를 넣는다 (Git Bash)
DEMO_DB_USER=chagok bash db/seed/run-demo-seed.sh
```

시연 전날 위 1~3을 다시 하면 그날 기준 날짜로 다시 만들어진다.

시연 계정으로 들어가기: 사장·정비사는 로그인 화면(S-01)에서 바로 로그인한다. 서비스 관리자(`admin` / `1234`)는 프론트 주소 끝에 `/admin`을 붙여 연다. 로그인 화면에는 관리자 전환 버튼이 없다(chagok-frontend#277, chagok-docs#368).

## 서비스 사용 점검용 보강 (chagok-backend#191)

공식 시연 시나리오 A·B(07 7.2~7.6)의 행은 그대로 두고, 파일 끝에 **화면·API를 눌러 점검하는 데이터**를 더했다. 07 7.5 기대값(오늘 예약 3건·오늘 연락할 고객 5명·재점검 대상 6대)은 바뀌지 않는다. 시드를 넣은 뒤 A 정비소(`owner_a`) 기준 숫자:

| 항목 | 값 |
|---|---|
| 정비소 A 계정 | 사장 1(`owner_a`) · 활성 정비사 3(`mech_a`·`mech_a2`·`mech_a3`) · **퇴사 1(`mech_old`, 비활성)**, 비밀번호는 모두 `1234` |
| 고객 / 차량 | 27명(익명화 2·비활성 1 포함) / 30대 |
| 이미 익명화된 고객 | 2명: 이름 `(삭제된 고객)`, 연락처 빈 값, 차량 번호 `익명-{id}`, 이력·예약 보존 |
| 보관 기간 경과(API 48) | 3명: 고예시(방문 없음) · 남예시(마지막 방문 5년 2개월) → 익명화(49) 성공 / 도예시(앞으로 예약 있음) → 409 `HAS_ACTIVE_RESERVATION`. 엄직전(4년 10개월)은 목록에 없고 49가 409 `RETENTION_NOT_REACHED`, 구휴면은 비활성 고객 |
| 예약 | 지난 4주 18건(완료 13·취소 3·노쇼 2, 퇴사자 담당은 지난 예약뿐) + 앞으로 3주 13건 + 기존 5건. **오늘 예약은 3건 그대로**. `mech_a2`가 앞으로 예약을 가장 많이 맡아 비활성화(50)가 409로 막힌다 |
| 정비 기록 / 연락 기록 | 117행(B 1행 포함) / 8행 |

- 새 고객은 동의 Y면 모든 항목이 여유·미확인뿐이고, 동의 N이면 도래·임박이 있어도 재점검 대상에 나오지 않는다(홈·대상 숫자 유지).
- 익명화(49)를 눌러 보면 그 고객 데이터가 실제로 바뀌므로, 점검이 끝나면 위 「시연 DB 준비 순서」로 DB를 새로 만들어 다시 넣는다.
- 보관 기간 경과 고객은 이전 시스템에서 옮겨 온 고객이라는 시연용 설정이라 정비소 개설일(D-38개월)보다 오래된 날짜를 쓴다.
