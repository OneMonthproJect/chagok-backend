# 차곡 · chagok-backend

차곡(정비소용 예약 CRM)의 Spring Boot API 서버입니다. 기획 문서·협업 규칙·코드 구조 규칙은 **[chagok-docs](../chagok-docs)** 에 있습니다.

| 무엇 | 어디 |
|---|---|
| 범위·기능 ID·ERD·API 명세 | `chagok-docs/docs/00·04·07·08` |
| 코드 구조 규칙 (백엔드 1~6·8·9장) | `chagok-docs/CONVENTIONS.md` |
| 브랜치·이슈·PR·릴리스 | `chagok-docs/CONTRIBUTING.md` |
| 처음 보는 팀원 안내 | `chagok-docs/docs/guide/GUIDE_레포구조_협업규칙_AI스킬안내.md` |

## 지금 상태

2026-12-08 기준 develop: 08 API 번호표의 01~84가 모두 있습니다(P0·P1 — 48·49 보관 기간 경과 고객 목록·익명화(F-CUS-11, `RetentionController`) 포함 — 와 D-70 예외 53·54, PM이 승인한 P2 확장). 코드 동결(2026-12-08 17:43 KST, develop `4fcb0ee`) 뒤 최종 통합검증 3회차까지 끝났고, 이후는 `fix/`·`docs/`만 받습니다(CONTRIBUTING 9장). 성능 측정 기록은 [`docs/performance/`](docs/performance/README.md)에 있습니다. Flyway는 `V1`~`V12`까지입니다(아래 「마이그레이션」). 다음 마일스톤 순서는 `chagok-docs` README 「지금 단계」를 봅니다.

| 항목 | 내용 |
|---|---|
| 기술 | Java 21, Spring Boot 4.1.2, Spring Data JPA, Spring Security, MySQL 8.0(CI·검증은 **8.0.46** 고정 — 아래 「로컬 DB 준비」), Flyway, Gradle 9.8.2 (Wrapper 포함) |
| 패키지 | `com.wanted.chagok` — `global` / `domain` / `screen` (CONVENTIONS 2장). `global`은 공통 기반 구현(아래 「공통 기반 사용법」), `domain`은 account·shop·customer·item·maintenance·reservation·cycle·contact·part(P2-E4 재고), `screen`은 target·visit·booking·admin·lifecycle·stats·businesshours(P2-E1) |
| 인증·인가 | 로그인 01(`POST /api/auth/login`, 사장·정비사)·02(`POST /api/admin/auth/login`, 서비스 관리자) → `domain/account`의 `AuthService`가 확인하고 `global/auth/JwtIssuer`가 JWT를 발급(HS256, 12시간, 서버에 저장하지 않음). 검증은 Spring Security OAuth2 Resource Server + Nimbus. `GET /actuator/health`·로그인 POST만 공개, `/api/admin/**` ADMIN, `/api/**` OWNER·MECHANIC(사장만 여는 API는 `SecurityConfig`에 따로), 그 밖 모두 거부. 보호된 정비소 API는 요청마다 `global/auth/AccountStatusFilter`가 계정 상태를 확인해 정지된 정비소(`SHOP_SUSPENDED` — 로그인뿐 아니라 이미 발급된 토큰의 요청도, 08 0.6 1b·06 2.1 D-97 S6)·비활성 계정(`ACCOUNT_INACTIVE`)·임시 비밀번호(`PASSWORD_CHANGE_REQUIRED`)·약관 동의 전 사장(`TERMS_AGREEMENT_REQUIRED`)·사업장 정보 입력 전 사장(`SHOP_PROFILE_REQUIRED`, P2-E1)이면 403 상태 코드를 돌려준다(08 0.6, 순서도 0.6 표대로). 401·403도 공통 응답 — 아래 「공통 기반 사용법」 |
| DB | MySQL 8, `ddl-auto: validate`, `open-in-view: false`, `jdbc.time_zone: Asia/Seoul`, `spring.sql.init.mode: never`(schema.sql·data.sql 자동 실행 안 함), 테이블은 Flyway만 만듦 |
| 마이그레이션 | `src/main/resources/db/migration/V1__init.sql` — 9개 테이블, 복합 FK 8개(`shop_id` 격리)·단일 FK 9개, UNIQUE·CHECK·인덱스 (07 3장·6.1). `V2__p0_remaining.sql` — P0-나머지 칼럼·CHECK와 이력 표 2개(07 4장·6장·6.4, chagok-backend#31). `V3__p1_schema.sql` — `staff.active`·`contact_log`·`terms_agreement`(07 3.3·4.3·4.4, chagok-backend#134). `V4__p1_d56_schema.sql` — `customer.status`·`customer.anonymized_at`·`vehicle.active`(D-56, chagok-backend#153). `V5`(예약 취소 시각)·`V6`(문자 템플릿)·`V7`(동의 이력)·`V8`(P2 확장: 재고·사업장정보·운영시간·취소 사유)·`V9`(예약 소요 칸)·`V10`(조회 인덱스)·`V11`(사업자등록번호 DB UNIQUE `uk_shop_brn_key`, 적용 전 확인은 파일 머리 주석)·`V12`(겹친 인덱스 삭제)는 각 파일 머리 주석과 이슈 PR을 따른다. 머지된 파일은 고치지 않는다. |
| 시연 데이터 | `db/seed/demo_seed.sql` (07 7장, classpath 밖, 서버가 자동으로 넣지 않음) — [`db/seed/README.md`](db/seed/README.md) |
| 구조 검사 | `src/test/java/…/architecture/ArchitectureTest.java` (ArchUnit). 검사 대상이 없는 규칙은 SKIPPED로 남는다(통과로 세지 않는다. 실행·건너뜀 개수는 CI 요약에서 확인 — `chagok-docs` TEST 2장) |
| 확인용 | `GET /actuator/health` → `{"status":"UP"}`면 DB 연결까지 성공 |

### 이 API가 쓰이는 화면 (코드 동결 `4fcb0ee` + frontend `309519c`)

M4 최종 통합검증 3회차(2026-12-08)에 동결 SHA로 띄워 찍은 실제 화면입니다(시연용 가상 데이터, 1440×900). 화면 19장 전체는 chagok-frontend `docs/screenshots/final-2026-12-08/`에 있습니다. API 번호는 `chagok-docs/docs/08`.

| S-02 홈 — API 04 (`screen/target` `HomeController`) | S-04 재점검 대상 — API 14 (`screen/target`, 상태는 `cycle`) |
|---|---|
| ![S-02 홈](docs/screenshots/S-02_home_week.png) | ![S-04 재점검 대상](docs/screenshots/S-04_reinspection.png) |
| **S-12 운영 분석 — API 58 (`screen/stats` `ReportController`, 사장)** | **S-13 운영 브리핑 — API 57 (`screen/target` `BriefingController`, 사장)** |
| ![S-12 운영 분석](docs/screenshots/S-12_report.png) | ![S-13 운영 브리핑](docs/screenshots/S-13_briefing.png) |

S-14 재고관리(API 75~82, `domain/part`. 화면은 사장만, 75·76 조회는 정비사도 S-08 「사용 부품」에서 씀): [캡처](docs/screenshots/S-14_inventory.png). 성능 측정(A·B·C·D 표·그래프·CSV)은 [`docs/performance/`](docs/performance/README.md)에 있습니다.

```text
chagok-backend/
├── gradlew · gradlew.bat · gradle/wrapper/      Gradle Wrapper (커밋 대상)
├── build.gradle · settings.gradle
├── db/seed/                                     시연 시드 (시연 전용 DB에만, 실행기로만)
├── docs/performance/ · docs/screenshots/        성능 측정 기록(A·B·C·D) · README용 화면 캡처
├── src/main/java/com/wanted/chagok/
│   ├── ChagokApplication.java
│   ├── global/       auth(JWT·LoginStaff·@CurrentStaff·계정 상태 필터) · config(Security·Clock·Auditing·Jackson) · error · response · validation(비밀번호·로그인 아이디 규칙) · web
│   ├── domain/       account · shop · customer · item · maintenance · reservation · cycle · contact · part
│   └── screen/       target · visit · booking · admin · lifecycle · stats · businesshours
├── src/main/resources/
│   ├── application.yaml
│   └── db/migration/         V{번호}__{설명}.sql — DB 담당자
└── src/test/java/com/wanted/chagok/
    ├── ChagokApplicationTests.java              @Tag("db") 앱 기동·Flyway·validate
    ├── architecture/ArchitectureTest.java
    ├── domain/ · screen/ · global/              기능·격리(X)·인증(EndpointGuardTest) 테스트, 이름에 04·08의 T·R·H·X ID
    ├── migration/V1InitMigrationTest.java       @Tag("db") 빈 DB에 V1→V12, 07 6.3 V1-1~V1-10·V1-12·V1-13 + 이후 버전 기대값 검사
    └── seed/DemoSeedFileTest.java · DemoSeedTest.java   시드 파일 검사(DB 없음) · @Tag("db") V1-11
```

## 실행

준비: JDK 21, 내 PC의 MySQL 8.0(되도록 8.0.46)과 그 안에 직접 만든 DB·계정(아래 「로컬 DB 준비」). Gradle은 따로 설치하지 않아도 됩니다(Wrapper가 받음).

```bash
cp .env.example .env          # Windows PowerShell: copy .env.example .env  → 값 채우기. 처음 한 번만(아래 주의)
./gradlew bootRun             # Windows: gradlew.bat bootRun
# 다른 창에서
curl http://localhost:8080/actuator/health    # {"status":"UP"}  (Windows PowerShell은 curl.exe — 그냥 curl은 Invoke-WebRequest라 보안 경고창이 뜬다)
```

**`.env`가 이미 있으면 `cp`(`copy`)를 다시 실행하지 않습니다.** 채워 둔 DB 비밀번호가 예시 값(`change-me`)으로 덮어써져 `Access denied for user 'chagok'`로 서버가 뜨지 않습니다. 값을 바꿀 때는 `.env`를 직접 고칩니다.

**IntelliJ**에서는 레포를 열면 `.run/`의 실행 설정 3개가 자동으로 보입니다(비밀값은 들어 있지 않고 `.env`를 그대로 씁니다).

| 실행 설정 | 하는 일 |
|---|---|
| `chagok 서버 실행 (bootRun)` | 서버 실행 (8080) |
| `chagok DB 테스트 (dbTest, chagok_test)` | `dbTest --rerun`. `DB_URL`만 테스트 DB `chagok_test`로 바꿔 실행(아래 「`dbTest`는 테스트 전용 DB로」) |
| `chagok 빌드 (build)` | `build` — DB 없는 테스트 |

| 명령 | 하는 일 | DB 필요 |
|---|---|---|
| `./gradlew bootRun` | 서버 실행 (8080). 시작할 때 Flyway가 `db/migration`을 적용 | ○ |
| `./gradlew build` | 컴파일 + DB 없는 테스트(ArchitectureTest·단위 테스트) | × |
| `./gradlew dbTest` | DB 테스트(`@Tag("db")`): 앱 기동·Flyway·JPA validate, V1 제약, 시드 적용, 이후 통합·격리 테스트. **빈 테스트 전용 DB에서** (아래) | ○ |
| `./gradlew tzTest` | `JvmTimeZoneDbTest`만 UTC로 시작한 별도 JVM에서 실행(UTC 서버에서도 앱이 Asia/Seoul로 고정돼 SQL로 넣은 시각을 같은 값으로 읽는지, backend#65). `dbTest`가 끝나면 자동으로 이어서 돈다(backend#122) | ○ |

테스트 리포트: `build/reports/tests/test/index.html`, `build/reports/tests/dbTest/index.html`. SKIPPED(건너뜀)는 "검사 대상이 아직 없어 검증되지 않음"이지 통과가 아닙니다.

### 로컬 DB 준비 (내 PC의 MySQL 8.0에 직접)

**버전**: CI `db-test`는 `mysql:8.0.46`으로 고정한다(`backend-ci.yml` 주석 — 콜레이션 가중치 시험 `AuthServiceDbTest`가 패치 버전에 따라 결과가 달라질 수 있음). `dbTest`를 로컬에서 돌릴 때도 8.0.46을 쓰면 CI와 같은 결과를 기대할 수 있다. 다른 8.0.x에서 그 시험만 다르게 나오면 버전 차이부터 확인한다.

DB는 용도별로 나눠 씁니다. 같은 DB를 두 용도로 쓰지 않습니다. 개발·테스트·시연 DB는 모두 각자 PC의 MySQL에 만들고, 팀이 함께 쓰는 DB는 없습니다. CI는 실행마다 새로 만드는 일회용 MySQL 컨테이너를 씁니다(아래 「CI」).

| 용도 | DB 이름 | 들어가는 것 |
|---|---|---|
| 개발 (`bootRun`) | `chagok` | Flyway가 만든 테이블 + 내가 화면·API로 넣은 데이터 |
| 테스트 (`dbTest`) | 예: `chagok_test` | 비어 있어야 함. 테스트는 트랜잭션을 롤백해 행을 남기지 않는다 |
| 시연 | `chagok_demo` | 시연 시드만 (`db/seed/run-demo-seed.sh`) |

```sql
-- 내 PC MySQL에서 (root 등 DB를 만들 수 있는 계정으로). 계정 이름·비밀번호는 각자 정한다
CREATE DATABASE chagok      CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE chagok_test CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE USER 'chagok'@'localhost' IDENTIFIED BY '내 비밀번호';
GRANT ALL ON chagok.*      TO 'chagok'@'localhost';
GRANT ALL ON chagok_test.* TO 'chagok'@'localhost';
```

테이블은 만들지 않습니다. 서버(`bootRun`)나 `dbTest`가 시작할 때 Flyway가 `V1__init.sql`부터 차례로 적용합니다. 이미 적용된 DB에서는 checksum만 확인하고 넘어갑니다(`Schema … is up to date`).

### `dbTest`는 테스트 전용 DB로

`dbTest`도 `.env`의 `DB_URL`을 읽습니다. 시드 테스트(`DemoSeedTest`)는 `shop`이 빈 DB를 전제로 하고, Flyway는 연결한 DB에 마이그레이션을 적용하므로 **개발 DB(`chagok`)로 돌리지 않습니다.** OS 환경변수가 `.env`보다 우선하므로 실행할 때만 테스트 DB로 바꿉니다. 앱을 띄우는 테스트라 `JWT_SECRET`도 필요합니다(`.env`에 있으면 그대로 쓰임, CI는 실행마다 임의 키를 만듦).

```bash
# Git Bash
DB_URL='jdbc:mysql://localhost:3306/chagok_test?characterEncoding=UTF-8&serverTimezone=Asia/Seoul' ./gradlew dbTest
```

```powershell
# PowerShell
$env:DB_URL = 'jdbc:mysql://localhost:3306/chagok_test?characterEncoding=UTF-8&serverTimezone=Asia/Seoul'; .\gradlew.bat dbTest; Remove-Item Env:DB_URL
```

같은 결과로 다시 돌리려면 `./gradlew dbTest --rerun` (환경변수만 바꾸면 Gradle이 "최신"으로 보고 건너뛸 수 있음). 테스트가 `shop`이 비어 있지 않다고 실패하면, 그 DB에 다른 데이터가 들어간 것입니다. 테스트 DB를 새로 만듭니다.

`flyway repair`나 `flyway_schema_history` 직접 수정으로 checksum 오류를 숨기지 않습니다. checksum 오류는 머지된 마이그레이션 파일이 바뀌었다는 뜻이므로 원인을 DB 담당자와 확인합니다. (데이터 때문에 적용이 실패한 경우는 아래 절 — 경우가 다릅니다.)

### 마이그레이션이 데이터 때문에 실패했을 때 (예: V11)

MySQL은 DDL을 되돌리지 못하므로 실패한 버전은 `flyway_schema_history`에 `success = 0`으로 남고, 그 뒤로는 기동할 때마다 Flyway 검증이 실패해 **서버가 뜨지 않습니다**. 그래서 화면·API(예: 관리자 54로 번호 고치기)로는 고칠 수 없습니다(M4 통합 검증 A2 DB-2에서 확인). V11은 다른 정비소와 같은 사업자등록번호가 이미 있으면 1062로 실패합니다. 이때 V10은 성공으로 남고 V11만 `success = 0`으로 남습니다(07 6장 V11 행).

1. 서버를 멈춘 채 V11 머리 주석의 「적용 전 확인」 SQL 두 개(하이픈·공백을 뺀 숫자로 같은 번호, 하이픈이 남은 옛 행)로 원인 행을 찾고, DB 담당자가 그 DB에서 `UPDATE shop SET brn = …`으로 고친다(두 SQL이 모두 0행이 될 때까지, 어느 번호가 맞는지는 서비스 관리자가 정함). 마이그레이션 파일은 고치지 않는다.
2. 실패 기록만 지우는 `flyway repair`를 그 DB에 한 번 실행한다(Flyway CLI 또는 Flyway Java API — 이 레포에는 repair용 Gradle 작업이 없다). 위 「checksum 오류를 숨기지 않는다」와 달리, 실패한 버전 기록(`success = 0`)을 지워 다시 적용하게 하는 용도에만 쓴다.
3. 서버를 다시 띄우면 V11·V12가 적용된다(`Successfully applied`).

운영·시연 DB에서는 새 버전을 올리기 전에 각 파일 머리 주석의 「적용 전 확인」을 먼저 돌려 0행인지 기록한다(V11).

## CI (`.github/workflows/backend-ci.yml`)

| 작업 | 하는 일 |
|---|---|
| wrapper | Wrapper 파일이 있는지(없으면 실패), 공식 jar인지(`gradle/actions/wrapper-validation`) |
| build | `./gradlew build` — 컴파일·DB 없는 테스트. 결과 요약(통과·실패·건너뜀)과 리포트 보관 |
| db-test | 일회용 MySQL 서비스 컨테이너 `mysql:8.0.46`(실행마다 새로 만들고 끝나면 사라짐, CI 전용 값) + `./gradlew dbTest`(이어서 `tzTest`) — 빈 DB에 Flyway 적용·앱 기동. 결과 요약과 리포트 보관 |

pr-check는 여기에 더해 **비밀값**(`.github/scripts/secret-scan.sh`)과 **DB·Flyway 규칙**(`.github/scripts/db-rules.sh`)을 검사합니다. 실패(❌)한 PR은 머지하지 않습니다(GitHub Free 운영이라 자동으로 막히지 않음, CONTRIBUTING 5장).

## 운영 실행 (`prod` 프로필)

공개 배포는 하지 않지만(D-87) 운영처럼 띄워 볼 때의 순서입니다. 백업·복원·롤백 절차는 운영 배포 전에 따로 정합니다(M4 통합 검증 OPS-1·OPS-2).

1. 대상 DB에서 새 마이그레이션의 「적용 전 확인」(파일 머리 주석, 예: V11)이 0행인지 확인한다.
2. 필수 환경변수(아래 「환경변수」 — `DB_URL`·`DB_USERNAME`·`DB_PASSWORD`·`JWT_SECRET`)와 `SPRING_PROFILES_ACTIVE=prod`를 넣고 띄운다. 값은 실행 환경에만 넣고 이미지·레포에 넣지 않는다.
   ```bash
   docker build -t chagok-backend .
   docker run --rm -p 8080:8080 --env-file <값 파일> -e SPRING_PROFILES_ACTIVE=prod chagok-backend
   # Docker 없이: SPRING_PROFILES_ACTIVE=prod java -jar build/libs/chagok-backend-0.0.1-SNAPSHOT.jar  (./gradlew bootJar 뒤)
   ```
3. `GET /actuator/health`가 `{"status":"UP"}`인지 본다(DB 연결까지 확인, 이미지는 HEALTHCHECK로 15초마다 본다).
4. 로그는 표준 출력(콘솔)으로만 나간다(파일 설정 없음). 모든 줄에 `[요청 ID]`가 있고 쿼리스트링·토큰은 남기지 않는다(아래 「공통 기반 사용법」 요청 로그).

## 환경변수

`.env`(Git 제외) 또는 OS 환경변수로 넣습니다. OS 환경변수가 우선합니다. 기본값이 없어서 빠지면 서버가 뜨지 않습니다.

| 이름 | 예 | 설명 |
|---|---|---|
| `DB_URL` | `jdbc:mysql://localhost:3306/chagok?characterEncoding=UTF-8&serverTimezone=Asia/Seoul` | 개발 DB. `dbTest`는 실행할 때 테스트 DB로 바꿈(위) |
| `DB_USERNAME` | `chagok` | 각자 로컬 MySQL에 생성한 DB 계정 이름(위 「로컬 DB 준비」의 `CREATE USER`) |
| `DB_PASSWORD` | | 그 계정의 비밀번호. 각자 정하고 공유·커밋하지 않는다 |
| `JWT_SECRET` | `openssl rand -base64 48`로 만든 값 | JWT 서명 키(HS256). **32바이트 이상**, 없거나 짧으면 서버가 뜨지 않는다. 각자 로컬에서 만들고 공유·커밋하지 않는다. CI db-test는 실행마다 새로 만든다 |

선택(비우면 기본값):

| 이름 | 예 | 설명 |
|---|---|---|
| `CHAGOK_CORS_ALLOWED_ORIGINS` | `https://admin.chagok.example,http://localhost:5173` | 다른 출처 화면에 API를 열 때만(08 0.1 CORS). 비우면 CORS를 켜지 않는다(화면은 같은 출처·Vite 프록시). 출처는 「스킴://호스트(:포트)」를 쉼표로, 경로·끝 슬래시 없이. `*`·와일드카드·`null`이나 모양이 틀린 값이면 **서버가 뜨지 않는다** |
| `CHAGOK_OBSERVABILITY_SLOW_REQUEST_MS` | `1000` | 요청 끝 로그의 느린 요청 기준(ms). 넘으면 같은 줄을 WARN·`SLOW`로 남긴다. 기본 1000 |
| `CHAGOK_OBSERVABILITY_SLOW_SQL_COUNT` | `50` | 요청 하나의 SQL 문장 수 기준. 넘으면 WARN·`SLOW`. 로그 끝의 `sql=N`은 Hibernate가 보낸 문장 수. 기본 50 |

공개 레포이므로 실제 값은 어디에도 커밋하지 않습니다. `dbTest`도 앱을 띄우므로 `JWT_SECRET`이 필요합니다.

**선택 — 외부 공공데이터 키** (API 59 주소 검색·60 사업자 상태조회, chagok-docs#317 02-2). 없어도 서버는 뜨고, 두 API는 `status: "UNAVAILABLE"`을 돌려줍니다(화면은 직접 입력). 키는 담당자가 신청해 각 실행 환경에만 넣고, 이슈·PR·로그·채팅에 쓰지 않습니다. 테스트·CI는 키 없이 로컬 가짜 서버로 돕니다.

| 이름 | 설명 |
|---|---|
| `CHAGOK_JUSO_API_KEY` | 행정안전부 도로명주소 검색 API 승인키 |
| `CHAGOK_NTS_SERVICE_KEY` | 공공데이터포털 「국세청 사업자등록정보 진위확인 및 상태조회」 일반 인증키 중 **Decoding** 값(서버가 인코딩해 보냄) |

**선택 — API 문서** (`CHAGOK_API_DOCS_ENABLED=true`, 기본 꺼짐): 로컬·시연에서만 켜면 `/swagger-ui/index.html`·`/v3/api-docs`에서 코드로 만든 API 목록을 본다(`/api/**`만, 권한 규칙은 그대로). 원본 명세는 chagok-docs 08이고 이 문서는 08과 다른 곳을 찾는 참고용이다. `prod` 프로필에서는 켜도 열리지 않는다(`application-prod.yaml`). `SPRINGDOC_*` 환경변수는 쓰지 않는다.

**운영 프로필** `prod`: 운영처럼 띄울 때는 `SPRING_PROFILES_ACTIVE=prod`를 꼭 넣습니다(`application-prod.yaml` — HTTPS 요청에 HSTS, API 문서는 `CHAGOK_API_DOCS_ENABLED=true`여도 닫힘). 빠뜨리면 기본 프로필로 떠서 HSTS가 빠집니다(API 문서는 기본값이 꺼짐이라 그대로 닫힘). Docker 이미지에도 프로필 기본값이 없으므로 실행할 때 넣습니다 — 아래 「운영 실행」.

**시연 프로필** `demo`: 시연용 시드를 넣은 시연 전용 DB에서만 `SPRING_PROFILES_ACTIVE=demo`로 띄웁니다. 시드 정비소의 가짜 사업자등록번호(`0000000001`·`0000000002`)는 외부를 부르지 않고 「시연용 예외」(`DEMO_EXCEPTION`)로 답합니다(`application-demo.yaml`). 기본·`prod` 프로필에서는 동작하지 않습니다(`DemoWhitelistProfileTest`). `prod`와 함께 켜면(`prod,demo`) 기동하지 않습니다(`DemoWhitelistGuard`).

## 공통 기반 사용법 (global)

| 필요한 것 | 쓰는 법 |
|---|---|
| 로그인한 계정 | Controller 파라미터 `@CurrentStaff LoginStaff staff` → `staff.shopId()`로만 정비소 데이터 조회(요청의 shopId는 받지 않음, 08 0.1). 서비스 관리자는 `LoginAdmin`(shopId 없음) |
| 성공 응답 | `return ApiResponse.ok(data);` — `{ success, data, error: null }` (08 0.2) |
| 업무 오류 | `throw new BusinessException(ErrorCode.NOT_FOUND)`, 화면 안내 값이 있으면 `new BusinessException(code, Map.of("reservationId", id))`, 입력 하나가 틀렸으면 `BusinessException.invalidField("reservedAt", "30분 단위로 입력해 주세요.")`. Controller에서 try/catch 하지 않는다 |
| 표준 예외 | `@Valid` 실패·잘못된 JSON·타입 불일치·필수 파라미터 누락·405·406·415 → 400 `INVALID_INPUT`, 없는 경로 → 404, `@Version` 충돌 → 409 `CONCURRENT_MODIFICATION`, `AccessDeniedException` → 403 `FORBIDDEN`, `ResponseStatusException` → 401·403·404는 그 코드·그 밖 4xx는 `INVALID_INPUT`·5xx는 `INTERNAL_ERROR`, 그 밖 → 500(내부 정보는 응답에 없음, 서버 로그에 요청 ID와 함께). DB 제약 위반을 `CONFLICT`로 바꾸지 않는다(08 0.3 M1 결정 A, 406·`ResponseStatusException`은 chagok-docs#186) |
| ErrorCode | 08 0.3과 1:1 — 지금 25개(이름·순서·상태는 `ApiResponseJsonTest.errorCodesMatchSpec`이 고정). 이미 정해진 코드로 해결되는 기능 이슈는 이 파일을 고치지 않는다. 새 코드는 08과 같은 PR로 |
| 입력 규칙 | 비밀번호·로그인 아이디 형식은 `global/validation`(`@PasswordRule`·`@LoginIdRule`) 한 곳. DTO에 어노테이션으로 붙이고 서비스에 규칙을 복사하지 않는다 |
| 지금 시각 | `Clock` 빈 주입 → `LocalDate.now(clock)`. `now()` 직접 호출 금지. 테스트는 `Clock.fixed(…)` |
| 생성·수정 시각 | Entity에 `@EntityListeners(AuditingEntityListener.class)` + `@CreatedDate`(updatable = false)·`@LastModifiedDate` (07 6.2). 값은 Clock 기준 |
| 일시 JSON | `LocalDateTime` → `"2026-11-24T10:00:00"`(시간대·소수 초 없음), `LocalDate` → `"2026-11-24"` (08 0.1) |
| 쪽 나누기 | `PageLimit limit = PageLimit.of(page, size)` (생략 0·20, 50 초과 → 50, 음수·0 이하 400) → `PageRequest.of(limit.page(), limit.size(), sort)`는 도메인에서 |
| 새 API 경로 | `SecurityConfig`에 등록하지 않은 경로는 닫혀 있다. 공개 경로는 로그인 01·02의 POST와 `GET /actuator/health`뿐이다(로그인 경로는 요청의 `Authorization`을 읽지 않음, D-72) |
| 요청 로그 | 모든 로그 줄에 `[요청 ID]`. 요청 끝에 메서드·경로·상태·시간 한 줄(쿼리스트링·토큰은 남기지 않음) |

토큰 클레임 규약(`sub`·`role`·`shopId`·`exp`)은 `global/auth/TokenClaims.java` 주석. 운영 발급은 `global/auth/JwtIssuer`(로그인 01·02에서만 호출, 토큰 문자열은 로그·예외 메시지에 남기지 않음)다. 테스트에서 로그인 없이 토큰이 필요하면 테스트 전용 `src/test/…/global/auth/TestJwts`를 쓴다.

## DB·Flyway 규칙

1. DB는 백엔드에서만 연결한다. 프론트는 REST API(08)로만 데이터를 쓴다.
2. 테이블은 Flyway 마이그레이션으로만 만든다. JPA는 `validate`만, `schema.sql`·`data.sql` 자동 실행은 쓰지 않는다.
3. 최초 마이그레이션(`V1__init.sql`)은 ERD(07) 확정 뒤 DB 담당자가 작성한다.
4. **`develop`에 들어간 마이그레이션 파일은 고치지 않는다.** 바꿀 게 있으면 새 버전 파일을 더한다(pr-check가 막음). 아직 머지 안 된 내 PR의 파일은 고쳐도 된다.
5. 파일 이름: `V{번호}__{설명}.sql` (예: `V1__init.sql`, `V2__add_inspect_result.sql`). 번호는 머지 순서대로, 겹치면 나중에 머지하는 쪽이 올린다.
6. 개발·테스트·시연 DB와 계정은 각자 내 PC의 MySQL에 직접 만든다(「로컬 DB 준비」, 시연 DB는 `db/seed/README.md`). 팀이 함께 쓰는 DB는 없다. 스키마는 DB에서 직접 바꾸지 않고 마이그레이션 PR로만 바꾸며, `db/`·`src/main/resources/db/` 변경은 DB관리가 리뷰한다(CODEOWNERS). 운영 DB를 두게 되면 그 생성·반영은 DB관리가 한다.
7. 확정되지 않은 P1·P2 기능의 테이블·컬럼은 미리 만들지 않는다(00, 07 4장).
8. 마이그레이션을 바꾸는 PR은 `chagok-docs`의 07 문서 PR 링크가 필요하다(CONTRIBUTING 7장).
9. 시연 데이터는 `db/seed/demo_seed.sql`에만 두고, 시연 전용 DB(`chagok_demo` 💡)에 `db/seed/run-demo-seed.sh`로만 넣는다. 서버 실행 때 자동으로 들어가지 않는다. 개발·운영 DB의 데이터를 지우지 않는다.
10. 1~5·9번 중 자동으로 찾을 수 있는 것은 pr-check(`db-rules.sh`)가 ❌로 표시한다.

## 아직 넣지 않은 것

| 무엇 | 언제 |
|---|---|
| 승인되지 않은 P2·Non-goal 기능 | 이번 프로젝트에서 착수하지 않음 (00 3장. 승인된 P2는 00 3.5 — D-96·D-101) |
| P2-E4 2단계(차량 호환·신청·발주·수량 분석) | 후속 개발 이관 (D-108, chagok-docs#397) |
| 저장 요청 키(FU-12)·토큰 DB 대조(FU-13) 등 | 후속 — `chagok-docs/docs/records/FOLLOWUP_후속개발항목.md` 6장(운영 배포 전 필수 표시) |

JWT는 B-1에서 Spring Security `oauth2-resource-server`(Nimbus JOSE)로 정했다(Jackson에 의존하지 않아 Spring Boot 4의 Jackson 3과 충돌 없음).

## 작업 폴더와 AI 설정

이 레포는 `chagok-docs` 옆에 있어야 합니다.

```text
chagok/
├── chagok-docs/
├── chagok-backend/    ← 여기
└── chagok-frontend/
```

Claude를 쓴다면 처음 한 번, 그리고 `chagok-docs`를 pull한 뒤 공용 AI 설정을 복사합니다 (Git Bash).

```bash
bash ../chagok-docs/scripts/sync-claude.sh
```

`.claude/rules·skills·agents`는 복사본이라 커밋되지 않습니다. 고칠 일이 있으면 `chagok-docs`에서 고칩니다.

## 작업할 때마다

```bash
git switch develop && git pull
git switch -c feature/#이슈번호-short-name     # 버그는 fix/, 설정은 chore/
# 작업 → 커밋 → push → develop으로 PR
```

명세(07·08)가 바뀌는 변경이면 `chagok-docs`에 문서 PR을 먼저(또는 함께) 올리고, 코드 PR 본문 「문서 PR」 칸에 링크를 적습니다. 마이그레이션이 바뀌었는데 링크가 없으면 pr-check가 머지를 막습니다.
