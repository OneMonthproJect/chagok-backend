-- =====================================================================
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
-- =====================================================================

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
