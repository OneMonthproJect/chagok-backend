-- =====================================================================
-- V7__p2_customer_consent_history.sql — 안내 수신 동의·철회 이력 (P2-B5, chagok-backend#210)
-- 원본: chagok-docs#323 B5 계약안(issuecomment-7371932716)·정정(issuecomment-7372407962), D-96
--
-- 이 파일에 넣는 것
--   - customer_consent_history: 동의가 켜지거나 꺼진 때마다 1행. 수정·삭제하지 않는다(updated_at 없음).
--
-- 이 파일에 넣지 않는 것
--   - 기존 고객의 이력. 기록 시작 전 변경은 알 수 없으므로 임의로 채우지 않는다.
--   - 시연 시드 변경.
--
-- 규칙
--   - customer_id 는 요청에서 온 값이라 복합 FK(shop_id 와 함께)로 다른 정비소 고객을 DB가 막는다.
--   - changed_by_staff_id 는 토큰의 계정이라 단일 FK 다 (07 5.1, V2 이력 표·contact_log·message_template 과 같은 방식).
--   - source 는 REGISTER(06 등록) · UPDATE(22 수정) · ANONYMIZE(49 익명화).
--   - changed_at 은 서버 Clock(Asia/Seoul). DEFAULT 없음.
--   - 이 파일은 develop 머지 후 고치지 않는다. 바꿀 것은 새 버전 파일로.
-- =====================================================================

CREATE TABLE customer_consent_history (
    id                  BIGINT      NOT NULL AUTO_INCREMENT,
    shop_id             BIGINT      NOT NULL,
    customer_id         BIGINT      NOT NULL,
    consent             BOOLEAN     NOT NULL,
    changed_at          DATETIME    NOT NULL,
    changed_by_staff_id BIGINT      NOT NULL,
    source              VARCHAR(20) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT ck_customer_consent_history_source CHECK (source IN ('REGISTER', 'UPDATE', 'ANONYMIZE')),
    -- 고객 복합 FK 인덱스이자 고객 한 명의 이력 최신순 조회용 (shop_id FK 인덱스도 겸함)
    INDEX idx_customer_consent_history_shop_id_customer_id_changed_at (shop_id, customer_id, changed_at),
    INDEX idx_customer_consent_history_changed_by_staff_id (changed_by_staff_id),
    CONSTRAINT fk_customer_consent_history_shop FOREIGN KEY (shop_id) REFERENCES shop (id),
    CONSTRAINT fk_customer_consent_history_customer FOREIGN KEY (shop_id, customer_id) REFERENCES customer (shop_id, id),
    CONSTRAINT fk_customer_consent_history_staff FOREIGN KEY (changed_by_staff_id) REFERENCES staff (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
