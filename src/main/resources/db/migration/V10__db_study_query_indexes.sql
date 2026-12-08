-- =====================================================================
-- V10__db_study_query_indexes.sql — 조회 인덱스 4개 (DB 개선 스터디 2회차, 영역 2·3)
-- 근거: 측정 복사본(예약 18.9만·정비 기록 22.6만·연락 2.9만·고객 4.6만 건)에서 EXPLAIN ANALYZE 3회 반복 중앙값 (개선가이드\DB_2)
--   1) reservation (shop_id, status, reserved_at)         — 홈·브리핑 「지난 RESERVED」(findNeedsAction): 31,940행 읽고 38행 → 상태로 바로 좁힘. 30 → 0.2 ms
--                                                           정비사 다음 예약(findFirst…Status…OrderByReservedAt)도 이 인덱스를 쓴다. 5.3 → 0.3 ms
--   2) maintenance_record (shop_id, record_date, service_item_id, record_type) — 운영분석 정비 집계(countByItemAndType). 인덱스만 읽는다(커버링). 8 → 1.5 ms
--   3) contact_log (shop_id, contacted_at)                — 운영분석 연락 기간 조회(findInPeriod): 정비소 연락 전부 + 정렬 → 기간만. 4.9 → 0.6 ms
--   4) customer (shop_id, created_at)                     — 고객 통계 신규 고객 수. 정비소 고객 전부 → 기간만(커버링). 8.7 → 0.1 ms
-- 대가: 인덱스 저장 공간 +25 MB(위 데이터), 쓰기 때 인덱스 4개를 더 고친다(측정은 영역 2 문서).
-- 만들지 않은 것: customer (shop_id, status, id) — 만들어 봤지만 고객 목록(ORDER BY id DESC LIMIT)에서 옵티마이저가 PRIMARY 역순을 계속 골라 쓰이지 않았다.
-- 표마다 ALTER 한 문장: InnoDB DDL은 문장 단위로 원자적이지만 여러 문장을 함께 되돌리지는 못한다(Atomic DDL ≠ transactional DDL).
--   중간 문장이 실패하면 앞 문장의 인덱스는 남는다 → 되돌리기는 아래 DROP을 있는 것만 실행하고 flyway repair.
-- ALGORITHM=INPLACE, LOCK=NONE: 만드는 동안 읽기·쓰기를 막지 않는다. 그렇게 못 하면 기다리지 않고 실패한다.
-- 되돌리는 방법(머지 전): ALTER TABLE reservation DROP INDEX idx_reservation_shop_id_status_reserved_at; (나머지 3개도 같은 방식)
-- 번호: develop 마지막이 V9라 V10~V12(사용자 결정 2026-12-07: 셋으로 나눔). 백엔드 스터디 토큰 버전(V10 초안)은 나중에 넣을 때 V13으로 이름을 바꾼다.
-- 순서: V10 인덱스 → V11 사업자등록번호 UNIQUE(기존 중복이 있으면 실패) → V12 겹친 인덱스 삭제. 실패 복구는 개선가이드\DB_2 문서.
-- 이 파일은 develop 머지 후 고치지 않는다. 바꿀 것은 새 버전 파일로.
-- =====================================================================

ALTER TABLE reservation
    ADD INDEX idx_reservation_shop_id_status_reserved_at (shop_id, status, reserved_at),
    ALGORITHM = INPLACE, LOCK = NONE;

ALTER TABLE maintenance_record
    ADD INDEX idx_maintenance_record_shop_id_record_date (shop_id, record_date, service_item_id, record_type),
    ALGORITHM = INPLACE, LOCK = NONE;

ALTER TABLE contact_log
    ADD INDEX idx_contact_log_shop_id_contacted_at (shop_id, contacted_at),
    ALGORITHM = INPLACE, LOCK = NONE;

ALTER TABLE customer
    ADD INDEX idx_customer_shop_id_created_at (shop_id, created_at),
    ALGORITHM = INPLACE, LOCK = NONE;
