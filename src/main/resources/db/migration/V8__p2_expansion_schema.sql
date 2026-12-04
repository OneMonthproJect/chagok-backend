-- =====================================================================
-- V8__p2_expansion_schema.sql — P2 확장 스키마 한 번에 (사용자 결정 2026-12-04: 기능별로 버전을 늘리지 않고 하나로)
--   1) 재고 (P2-E4, chagok-backend#235)          — part · stock_movement · maintenance_part_usage
--   2) 사업장정보·운영시간 (P2-E1, chagok-backend#232) — shop 칼럼 6개 · shop_business_hours · shop_closure · shop_change_log
--   3) 취소 사유·연락 → 예약 연결 (P2-E2 3단계, chagok-backend#233) — reservation.cancel_reason · contact_log_id
-- 승인: PM chagok-docs#315 ①③④⑤⑧(D-101). 번호·스키마는 DB 담당(softy20) 승인 뒤 머지한다.
-- 「DB 선행」 PR이다(V6·V7과 같은 방식) — 표·칼럼만 먼저 넣고, 각 기능 코드는 이 파일이 develop에 들어간 뒤 기능 PR이 붙는다.
-- 원래 따로 쓴 세 후보 파일(V8 재고·V9 사업장정보·V10 취소 사유)을 순서대로 옮겼다. 옮긴 뒤 DB 담당 리뷰로 바꾼 것은 두 가지다:
--   2)절 운영시간 범위 CHECK(ck_shop_business_hours_range), 3)절 연락 연결 복합 FK(contact_log UNIQUE(shop_id, id) 포함).
-- 이 파일은 develop 머지 후 고치지 않는다. 바꿀 것은 새 버전 파일로.
-- =====================================================================

-- ---------------------------------------------------------------------
-- 1) 재고 (원문: V8__p2_inventory.sql)
-- V8__p2_inventory.sql — 정비 부품 재고 표 (P2-E4 1단계, chagok-backend#235)
-- 원본: chagok-docs#335 계약 issuecomment-7396500191 1장(표 후보)·확정값 1~7, 빈칸 확정 issuecomment-7397530498, 07 5.1·6.1 규칙
-- 번호: V7(chagok-backend#238 동의 이력) 뒤 후보. 번호·스키마는 softy20 승인 뒤 확정한다(먼저 머지되는 쪽이 번호를 가져가고 나중 PR이 올린다)
--
-- 이 파일에 넣는 것
--   1. part                   — 정비소 부품 마스터 + 현재고
--   2. stock_movement         — 재고 이동 이력(추가만, 수정·삭제 없음). 모든 수량 변경은 이 표를 거친다
--   3. maintenance_part_usage — 방문(visit_key)에 쓴 부품(재고·외부 구매·고객 지참). API 83·84·12 parts(2차 코드)가 쓴다
--
-- 이 파일에 넣지 않는 것
--   - 금액 칼럼(매입 단가·자산금액·금액 회전율) — chagok-docs#315 ② 제외, D-98
--   - 기존 표 변경, 시연 시드, 재고 상태(품절·부족·정상) 칼럼 — 상태는 조회 때 계산한다(CONVENTIONS 1장 6번)
--
-- 규칙
--   - 정비소 데이터라 모두 shop_id 를 갖고, 같은 정비소 안의 행끼리만 복합 FK 로 잇는다(07 5.1, I-3).
--     그래서 part 에 UNIQUE(shop_id, id) 를 둔다. stock_movement.staff_id 는 토큰의 계정이라 단일 FK(contact_log.staff_id 와 같음).
--   - 수량은 DECIMAL(10,2). 단위 EA 는 정수만, L 은 소수 둘째 자리까지 — 단위별 검사는 서버가 한다. 0 ~ 99,999.99.
--   - current_quantity ≥ 0 은 마지막 방어선이다. 서버가 먼저 행을 잠그고 409 INSUFFICIENT_STOCK 으로 막는다(확정값 1).
--   - UNIQUE(shop_id, part_no) 는 utf8mb4 기본 정렬(대소문자 무시)로 비교한다 — 품번 중복은 대소문자 무시(빈칸 확정 16).
--     서비스가 먼저 409 CONFLICT 로 막고, 동시에 같은 품번이 들어오면 이 이름의 제약 위반을 409 로 바꾼다.
--   - stock_movement 는 after = before + delta 를 CHECK 로 지킨다. vehicle_id·visit_key 는 정비 사용(MAINTENANCE_*)일 때만 채운다(이 조건은 서버가 지킨다 — CHECK 없음).
--   - created_at·updated_at 은 DATETIME NOT NULL, DEFAULT 없음(서버가 넣는다). version 만 기본 0.
--   - 이 파일은 develop 머지 후 고치지 않는다. 바꿀 것은 새 버전 파일로.
-- ---------------------------------------------------------------------

CREATE TABLE part (
    id               BIGINT        NOT NULL AUTO_INCREMENT,
    shop_id          BIGINT        NOT NULL,
    part_no          VARCHAR(40)   NOT NULL,
    name             VARCHAR(50)   NOT NULL,
    category         VARCHAR(20)   NOT NULL,
    manufacturer     VARCHAR(50)   NULL,
    spec             VARCHAR(100)  NULL,
    unit             VARCHAR(5)    NOT NULL,
    current_quantity DECIMAL(10,2) NOT NULL,
    safety_quantity  DECIMAL(10,2) NOT NULL,
    location         VARCHAR(50)   NULL,
    supplier_name    VARCHAR(50)   NULL,
    last_in_at       DATETIME      NULL,
    last_used_at     DATETIME      NULL,
    active           BOOLEAN       NOT NULL DEFAULT TRUE,
    version          INT           NOT NULL DEFAULT 0,
    created_at       DATETIME      NOT NULL,
    updated_at       DATETIME      NOT NULL,
    PRIMARY KEY (id),
    -- 복합 FK 대상 + shop_id FK 인덱스 겸용
    CONSTRAINT uk_part_shop_id_id UNIQUE (shop_id, id),
    CONSTRAINT uk_part_shop_id_part_no UNIQUE (shop_id, part_no),
    CONSTRAINT ck_part_category
        CHECK (category IN ('OIL', 'FILTER', 'BRAKE', 'ELECTRIC', 'IGNITION', 'TIRE', 'CONSUMABLE', 'ETC')),
    CONSTRAINT ck_part_unit CHECK (unit IN ('EA', 'L')),
    CONSTRAINT ck_part_current_quantity CHECK (current_quantity >= 0 AND current_quantity <= 99999.99),
    CONSTRAINT ck_part_safety_quantity CHECK (safety_quantity >= 0 AND safety_quantity <= 99999.99),
    -- 75 목록: 정비소 안 이름순
    INDEX idx_part_shop_id_name (shop_id, name),
    CONSTRAINT fk_part_shop FOREIGN KEY (shop_id) REFERENCES shop (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE stock_movement (
    id              BIGINT        NOT NULL AUTO_INCREMENT,
    shop_id         BIGINT        NOT NULL,
    part_id         BIGINT        NOT NULL,
    type            VARCHAR(30)   NOT NULL,
    delta           DECIMAL(10,2) NOT NULL,
    before_quantity DECIMAL(10,2) NOT NULL,
    after_quantity  DECIMAL(10,2) NOT NULL,
    staff_id        BIGINT        NOT NULL,
    vehicle_id      BIGINT        NULL,
    visit_key       CHAR(36)      NULL,
    memo            VARCHAR(200)  NULL,
    created_at      DATETIME      NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT ck_stock_movement_type CHECK (type IN ('INITIAL', 'PURCHASE_IN', 'RETURN_IN', 'DISPOSE', 'SUPPLIER_RETURN',
                                                      'STOCKTAKE', 'MAINTENANCE_OUT', 'MAINTENANCE_CORRECTION')),
    CONSTRAINT ck_stock_movement_after CHECK (after_quantity = before_quantity + delta),
    CONSTRAINT ck_stock_movement_quantity CHECK (before_quantity >= 0 AND after_quantity >= 0),
    -- 복합 FK 인덱스이자 82 이력 조회용
    INDEX idx_stock_movement_shop_id_part_id_created_at (shop_id, part_id, created_at),
    INDEX idx_stock_movement_shop_id_vehicle_id (shop_id, vehicle_id),
    INDEX idx_stock_movement_staff_id (staff_id),
    CONSTRAINT fk_stock_movement_shop FOREIGN KEY (shop_id) REFERENCES shop (id),
    CONSTRAINT fk_stock_movement_part FOREIGN KEY (shop_id, part_id) REFERENCES part (shop_id, id),
    CONSTRAINT fk_stock_movement_vehicle FOREIGN KEY (shop_id, vehicle_id) REFERENCES vehicle (shop_id, id),
    CONSTRAINT fk_stock_movement_staff FOREIGN KEY (staff_id) REFERENCES staff (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE maintenance_part_usage (
    id         BIGINT        NOT NULL AUTO_INCREMENT,
    shop_id    BIGINT        NOT NULL,
    vehicle_id BIGINT        NOT NULL,
    visit_key  CHAR(36)      NOT NULL,
    part_id    BIGINT        NOT NULL,
    quantity   DECIMAL(10,2) NOT NULL,
    source     VARCHAR(20)   NOT NULL,
    created_at DATETIME      NOT NULL,
    updated_at DATETIME      NOT NULL,
    PRIMARY KEY (id),
    -- 같은 방문에 같은 부품은 한 줄(계약 2장 UsageInput). 83 조회(shop_id, visit_key)의 인덱스도 겸한다
    CONSTRAINT uk_maintenance_part_usage_shop_id_visit_key_part_id UNIQUE (shop_id, visit_key, part_id),
    CONSTRAINT ck_maintenance_part_usage_source CHECK (source IN ('STOCK', 'EXTERNAL', 'CUSTOMER')),
    CONSTRAINT ck_maintenance_part_usage_quantity CHECK (quantity > 0 AND quantity <= 99999.99),
    INDEX idx_maintenance_part_usage_shop_id_part_id (shop_id, part_id),
    INDEX idx_maintenance_part_usage_shop_id_vehicle_id (shop_id, vehicle_id),
    CONSTRAINT fk_maintenance_part_usage_shop FOREIGN KEY (shop_id) REFERENCES shop (id),
    CONSTRAINT fk_maintenance_part_usage_part FOREIGN KEY (shop_id, part_id) REFERENCES part (shop_id, id),
    CONSTRAINT fk_maintenance_part_usage_vehicle FOREIGN KEY (shop_id, vehicle_id) REFERENCES vehicle (shop_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- ---------------------------------------------------------------------
-- 2) 사업장정보·운영시간 (원문: V9__p2_shop_profile.sql)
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
-- ---------------------------------------------------------------------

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
    -- TIME 칼럼은 24:00:00·음수·838시간까지 받으므로 하루 안(00:00 ~ 23:30)으로 묶는다 (softy20 리뷰, 계약은 23:30까지)
    CONSTRAINT ck_shop_business_hours_range CHECK (
        (open_time IS NULL OR open_time BETWEEN TIME '00:00:00' AND TIME '23:30:00')
        AND (close_time IS NULL OR close_time BETWEEN TIME '00:00:00' AND TIME '23:30:00')
        AND (break_start IS NULL OR break_start BETWEEN TIME '00:00:00' AND TIME '23:30:00')
        AND (break_end IS NULL OR break_end BETWEEN TIME '00:00:00' AND TIME '23:30:00')),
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

-- ---------------------------------------------------------------------
-- 3) 취소 사유·연락 → 예약 연결 (원문: V10__p2_cancel_reason_contact_link.sql)
-- V10__p2_cancel_reason_contact_link.sql — 취소 사유·연락 → 예약 연결 (P2-E2 3단계, chagok-backend#233)
-- 원본: PM 승인 chagok-docs#315 issuecomment-7371973194 ⑧(취소 사유·연락↔예약 연결), 정정 7372049685,
--       지표 초안 chagok-docs#335 issuecomment-7372347228 #28·#37·#38, 3단계 계약 chagok-docs#335(이 PR과 같은 날 댓글)
--
-- (한 파일로 합치며 바꾼 것: 후보 번호 안내를 지우고, softy20 리뷰대로 연락 연결 FK를 단일 → 복합 FK로 바꿨다)
--
-- 1. reservation.cancel_reason — 취소(API 20) 때 고르는 선택값. 고르지 않으면 NULL(「미입력」). 취소가 아니면 늘 NULL
--    (취소에서 다른 상태로 정정하면 코드가 비운다 — canceled_at과 같은 규칙). 과거 취소는 NULL 그대로(지어내지 않음).
-- 2. reservation.contact_log_id — 「예약함」 연락 기록에서 바로 등록한 예약(API 16 contactLogId)이 그 연락을 가리킨다.
--    연락 기록은 바꾸지 않는 이력이라 예약 쪽에 둔다. 연락 하나에 예약 하나(UNIQUE, NULL은 여러 개 가능).
--    정비소 관계라 07 5.1대로 (shop_id, contact_log_id) → contact_log(shop_id, id) 복합 FK로 잇는다(다른 정비소 연락은 DB가 1452로 막음).
--    그래서 contact_log에 UNIQUE(shop_id, id)를 더하고, 복합 FK 인덱스 idx_reservation_shop_id_contact_log_id를 둔다.
--    같은 고객·결과 RESERVED는 서버가 확인한다(08 16).
-- 기본값 없음. 시연 시드 변경 없음.
-- ---------------------------------------------------------------------

ALTER TABLE contact_log
    ADD CONSTRAINT uk_contact_log_shop_id_id UNIQUE (shop_id, id);

ALTER TABLE reservation
    ADD COLUMN cancel_reason  VARCHAR(20) NULL,
    ADD COLUMN contact_log_id BIGINT      NULL,
    ADD CONSTRAINT ck_reservation_cancel_reason CHECK (
        cancel_reason IS NULL
        OR (status = 'CANCELED'
            AND cancel_reason IN ('CUSTOMER_SCHEDULE', 'DONE_ELSEWHERE', 'NOT_NEEDED', 'SHOP_SCHEDULE', 'OTHER'))),
    ADD CONSTRAINT uk_reservation_contact_log_id UNIQUE (contact_log_id),
    ADD INDEX idx_reservation_shop_id_contact_log_id (shop_id, contact_log_id),
    ADD CONSTRAINT fk_reservation_contact_log FOREIGN KEY (shop_id, contact_log_id) REFERENCES contact_log (shop_id, id);
