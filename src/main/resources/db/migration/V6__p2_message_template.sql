-- =====================================================================
-- V6__p2_message_template.sql — 문자 템플릿 표 (P2-A2, chagok-backend#207)
-- 원본: chagok-docs#323 PM 확정 댓글(A2 계약 ①~⑩), chagok-backend#207 DB 요청, 07 5.1·6.1 규칙
--
-- 이 파일에 넣는 것
--   1. message_template — 정비소가 유형별로 고쳐 쓰는 문자 본문 (표 한 개)
--
-- 이 파일에 넣지 않는 것
--   - 기본 행(시드). 행이 없으면 코드의 기본 문장을 쓴다. 기본 문장을 고쳐도 고치지 않은 정비소는 따라간다.
--   - 기존 표 변경. 시연 시드 변경.
--   - Entity·API 62~65 (chagok-backend#207 의 코드가 맡는다). 이 파일은 스키마만.
--
-- 규칙
--   - type 은 지금 'CYCLE' 하나만 허용한다. 유형이 늘면 새 버전 파일로 CHECK 를 바꾼다.
--   - UNIQUE(shop_id, type) 은 shop_id FK 인덱스를 겸하고, 첫 저장이 겹칠 때 서비스가 이 이름으로 409 로 바꾼다.
--     그래서 이름을 uk_message_template_shop_id_type 으로 고정한다.
--   - updated_by_staff_id 는 토큰의 계정이라 단일 FK 다 (07 5.1, contact_log.staff_id 와 같은 방식).
--   - created_at·updated_at 은 DATETIME NOT NULL, DEFAULT 없음(서버가 넣는다). version 만 기본 0.
--   - 본문 길이(1~500자)는 서버가 먼저 검증한다. 여기 VARCHAR(500)은 마지막 방어선이다.
--   - 이 파일은 develop 머지 후 고치지 않는다. 바꿀 것은 새 버전 파일로.
-- =====================================================================

CREATE TABLE message_template (
    id                  BIGINT       NOT NULL AUTO_INCREMENT,
    shop_id             BIGINT       NOT NULL,
    type                VARCHAR(30)  NOT NULL,
    body                VARCHAR(500) NOT NULL,
    version             INT          NOT NULL DEFAULT 0,
    updated_by_staff_id BIGINT       NOT NULL,
    created_at          DATETIME     NOT NULL,
    updated_at          DATETIME     NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_message_template_shop_id_type UNIQUE (shop_id, type),
    CONSTRAINT ck_message_template_type CHECK (type IN ('CYCLE')),
    INDEX idx_message_template_updated_by_staff_id (updated_by_staff_id),
    CONSTRAINT fk_message_template_shop FOREIGN KEY (shop_id) REFERENCES shop (id),
    CONSTRAINT fk_message_template_staff FOREIGN KEY (updated_by_staff_id) REFERENCES staff (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
