-- =====================================================================
-- V5__p1_reservation_canceled_at.sql — 예약 취소 시각 (chagok-backend#224)
-- 원본: chagok-docs#315 ㉑ (PM 승인), chagok-docs#317 (04 운영 분석 계약)
--
-- 이 파일에 넣는 것
--   1. reservation.canceled_at — 취소 처리 시각. NULL 이면 「기록 전 취소(시각 미상)」 또는 취소가 아닌 예약.
--   2. ck_reservation_canceled_at_status — 취소 시각은 CANCELED 예약에만 있다.
--
-- 이 파일에 넣지 않는 것
--   - Entity 매핑·API 20·40 기록·57·58 산식. 이 파일은 스키마만. 칼럼을 쓰는 코드는 이 칼럼이 develop 에 들어온 뒤에 올린다.
--   - 인덱스. 취소 집계는 (shop_id, reserved_at) 범위로 먼저 좁힌다. 실측 뒤 느리면 새 버전으로 더한다.
--   - 시연 시드 변경. 기존 행은 NULL 이라 시드는 그대로 둔다. 취소 예약의 취소 시각은 V6·V7 까지 올린 뒤 시드를 한 번에 고친다.
--   - 금액 칼럼 등 다른 변경.
--
-- 규칙
--   - 기존 행은 NULL 그대로다. 이미 CANCELED 인 행도 updated_at 등으로 추정해 채우지 않는다
--     (updated_at 은 취소 뒤 메모 정정·재배정에도 바뀌어 취소 시각이 아니다).
--   - DEFAULT 없음. 값은 서버 Clock(Asia/Seoul)이 넣는다.
--   - 제약 이름: ck_{테이블}_{칼럼} 을 `_` 로 이어 짓는다 (V4 의 ck_customer_status_anonymized_at 과 같은 방식).
--   - 이 파일은 develop 머지 후 고치지 않는다. 바꿀 것은 새 버전 파일로.
-- =====================================================================

ALTER TABLE reservation
    ADD COLUMN canceled_at DATETIME NULL,
    -- 취소 시각은 취소된 예약에만 둔다. 취소에서 다른 상태로 정정(API 40)되면 코드가 NULL 로 비워야 한다.
    ADD CONSTRAINT ck_reservation_canceled_at_status CHECK (canceled_at IS NULL OR status = 'CANCELED');
