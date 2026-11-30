-- =====================================================================
-- V4__d56_customer_vehicle_status.sql — D-56 칼럼 (chagok-backend#153)
-- 원본: chagok-docs docs/07_data_ERD_DB설계서.md (3.4, 3.5, 6장, 6.1 이름 규칙)
--
-- 이 파일에 넣는 것
--   1. customer.status         — 고객 상태 ACTIVE / INACTIVE / ANONYMIZED (F-CUS-10, 07 3.4)
--   2. customer.anonymized_at  — 익명화 시각 (F-CUS-11, 07 3.4)
--   3. vehicle.active          — 차량 비활성화. 차량은 영구 보존이라 삭제 없이 비활성만 (07 3.5)
--
-- 이 파일에 넣지 않는 것
--   - Entity 매핑·API·화면 (34-1·34-2가 맡는다). 이 파일은 스키마만.
--   - 인덱스 (07 3.4·3.5 인덱스 목록에 없다)
--   - status = 'ANONYMIZED' 와 anonymized_at 을 묶는 CHECK (07은 CHECK IN 만 적는다)
--   - 시연 시드 변경. 기존 행은 기본값으로 채워지므로 시드는 그대로 둔다.
--
-- 규칙
--   - 기존 행은 기본값으로 채워진다 (고객 'ACTIVE', 차량 TRUE, anonymized_at NULL). 데이터 변환 없음.
--   - 값을 쓰지 않는 기존 INSERT 코드·Entity 도 깨지지 않는다 (NOT NULL DEFAULT / NULL).
--   - 제약 이름: ck_{테이블}_{칼럼} (07 6.1), 64자 이하.
--   - 이 파일은 develop 머지 후 고치지 않는다. 바꿀 것은 새 버전 파일로.
-- =====================================================================

-- 1·2. customer — 상태와 익명화 시각 (07 3.4)
ALTER TABLE customer
    ADD COLUMN status        VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    ADD COLUMN anonymized_at DATETIME    NULL,
    ADD CONSTRAINT ck_customer_status CHECK (status IN ('ACTIVE', 'INACTIVE', 'ANONYMIZED'));

-- 3. vehicle — 비활성화 (07 3.5)
ALTER TABLE vehicle ADD COLUMN active BOOLEAN NOT NULL DEFAULT TRUE;
