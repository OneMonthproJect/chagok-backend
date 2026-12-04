-- =====================================================================
-- V9__p2_shop_profile.sql — 사업장정보·운영시간·임시 휴무·변경 이력 (P2-E1, chagok-backend#232)
-- 원본: chagok-docs#335 E1 계약 확정 issuecomment-7382745373, 제안 기본값 issuecomment-7396755488,
--       PM 승인 chagok-docs#315 정정 7372049685 ③④⑤
--
-- ⚠️ 번호는 후보다. V7 = chagok-backend#238(동의 이력), V8 = chagok-backend#247(재고) 뒤. Flyway out-of-order가 꺼져 있어
--    이 파일은 V7·V8이 develop에 들어간 뒤에만 머지한다. 번호·표·칼럼은 DB 담당(softy20) 승인 뒤 확정한다.
--
-- 이 파일에 넣는 것
--   1. shop 칼럼: 대표자 성명·전화번호, 사업장정보 version, 운영시간 version, 운영시간 적용 시작일, 필수정보 완료 시각
--   2. shop_business_hours — 요일별 운영시간 (정비소마다 7행, 행이 없으면 운영시간 미설정)
--   3. shop_closure — 임시 휴무일
--   4. shop_change_log — 사업장정보·운영시간·임시 휴무 변경 이력 (조회 API는 이번 범위 밖)
--
-- 이 파일에 넣지 않는 것
--   - shop.brn UNIQUE. 사업자등록번호 중복 금지는 결정 이슈 chagok-docs#349 에서 정하고, DB 보장은 DB 담당이 따로 정한다
--     (D-73 「UNIQUE 없음」을 이 파일에서 바꾸지 않는다). 이 단계의 중복 확인은 서버(API 68) 검사만이다.
--   - 기존 정비소 값 채우기. 새 칼럼은 NULL로 두고 「누락」으로 보인다(값을 지어내지 않음, 계약 1장).
--   - 시연 시드(완료 상태)는 db/seed 에서 DB 담당이 맞춘다.
--
-- 규칙
--   - 두 version은 따로 센다. 사업장정보(68·관리자 54)와 운영시간(70)이 서로의 저장을 409로 막지 않게 한다.
--     서버는 shop 행을 잠근 뒤(SELECT … FOR UPDATE) 비교·증가하므로 JPA @Version을 쓰지 않는다.
--   - 운영시간은 30분 단위, 자정 넘김·24:00 없음, 휴게는 둘 다 있거나 둘 다 없음(서버가 먼저 검증, CHECK는 마지막 방어선).
--   - 임시 휴무는 정비소 안에서 날짜 하나에 한 행(UNIQUE). 겹치면 서버가 409 CONFLICT로 바꾼다.
--   - 이력의 actor_id는 직원(STAFF) 또는 서비스 관리자(ADMIN)라 FK를 두지 않는다(actor_type으로 구분).
--   - created_at·updated_at은 DATETIME NOT NULL, DEFAULT 없음(서버가 넣는다). version 만 기본 0.
--   - 이 파일은 develop 머지 후 고치지 않는다. 바꿀 것은 새 버전 파일로.
-- =====================================================================

ALTER TABLE shop
    ADD COLUMN owner_name           VARCHAR(30) NULL,
    ADD COLUMN owner_phone          VARCHAR(20) NULL,
    ADD COLUMN profile_version      INT         NOT NULL DEFAULT 0,
    ADD COLUMN hours_version        INT         NOT NULL DEFAULT 0,
    ADD COLUMN hours_effective_from DATE        NULL,
    ADD COLUMN profile_completed_at DATETIME    NULL;

CREATE TABLE shop_business_hours (
    id          BIGINT      NOT NULL AUTO_INCREMENT,
    shop_id     BIGINT      NOT NULL,
    weekday     VARCHAR(10) NOT NULL,
    closed      BOOLEAN     NOT NULL,
    open_time   TIME        NULL,
    close_time  TIME        NULL,
    break_start TIME        NULL,
    break_end   TIME        NULL,
    created_at  DATETIME    NOT NULL,
    updated_at  DATETIME    NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_shop_business_hours_shop_id_weekday UNIQUE (shop_id, weekday),
    CONSTRAINT ck_shop_business_hours_weekday
        CHECK (weekday IN ('MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY')),
    CONSTRAINT ck_shop_business_hours_times CHECK (
        (closed = TRUE AND open_time IS NULL AND close_time IS NULL AND break_start IS NULL AND break_end IS NULL)
        OR (closed = FALSE AND open_time IS NOT NULL AND close_time IS NOT NULL AND open_time < close_time
            AND ((break_start IS NULL AND break_end IS NULL)
                 OR (break_start IS NOT NULL AND break_end IS NOT NULL
                     AND open_time <= break_start AND break_start < break_end AND break_end <= close_time)))),
    CONSTRAINT ck_shop_business_hours_half_hour CHECK (
        (open_time IS NULL OR (MINUTE(open_time) IN (0, 30) AND SECOND(open_time) = 0))
        AND (close_time IS NULL OR (MINUTE(close_time) IN (0, 30) AND SECOND(close_time) = 0))
        AND (break_start IS NULL OR (MINUTE(break_start) IN (0, 30) AND SECOND(break_start) = 0))
        AND (break_end IS NULL OR (MINUTE(break_end) IN (0, 30) AND SECOND(break_end) = 0))),
    CONSTRAINT fk_shop_business_hours_shop FOREIGN KEY (shop_id) REFERENCES shop (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE shop_closure (
    id           BIGINT      NOT NULL AUTO_INCREMENT,
    shop_id      BIGINT      NOT NULL,
    closure_date DATE        NOT NULL,
    reason       VARCHAR(50) NULL,
    created_at   DATETIME    NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_shop_closure_shop_id_closure_date UNIQUE (shop_id, closure_date),
    CONSTRAINT fk_shop_closure_shop FOREIGN KEY (shop_id) REFERENCES shop (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE shop_change_log (
    id           BIGINT       NOT NULL AUTO_INCREMENT,
    shop_id      BIGINT       NOT NULL,
    actor_type   VARCHAR(10)  NOT NULL,
    actor_id     BIGINT       NOT NULL,
    field        VARCHAR(30)  NOT NULL,
    before_value VARCHAR(200) NULL,
    after_value  VARCHAR(200) NULL,
    created_at   DATETIME     NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT ck_shop_change_log_actor_type CHECK (actor_type IN ('STAFF', 'ADMIN')),
    INDEX idx_shop_change_log_shop_id_created_at (shop_id, created_at),
    CONSTRAINT fk_shop_change_log_shop FOREIGN KEY (shop_id) REFERENCES shop (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
