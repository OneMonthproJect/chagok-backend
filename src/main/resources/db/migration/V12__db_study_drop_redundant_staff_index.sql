-- =====================================================================
-- V12__db_study_drop_redundant_staff_index.sql — 겹치는 인덱스 1개 삭제 (DB 개선 스터디 2회차, 영역 1)
-- 왜: idx_staff_shop_id(shop_id)는 uk_staff_shop_id_id(shop_id, id)의 왼쪽 앞부분과 같다. InnoDB 보조 인덱스는 뒤에 PK(id)를 붙여 두므로
--     두 인덱스는 같은 순서·같은 내용이다. fk_staff_shop(shop_id)에 필요한 인덱스는 uk_staff_shop_id_id가 대신한다.
--     전체 표 인덱스를 훑은 결과 이렇게 겹치는 것은 이 하나뿐이다(개선가이드\DB_2 logs/01_before_index_list.tsv).
-- 효과: 직원 행을 쓸 때 고칠 인덱스가 하나 준다. 직원은 정비소당 몇 명이라 성능 차이보다 정리(같은 일을 하는 인덱스 하나만)가 목적이다.
-- 온라인: 보조 인덱스 삭제는 INPLACE, 메타데이터만 바꾼다.
-- 되돌리는 방법(머지 전): ALTER TABLE staff ADD INDEX idx_staff_shop_id (shop_id);
-- 번호: V10 파일 머리 주석의 규칙과 같다. 이 파일은 develop 머지 후 고치지 않는다. 바꿀 것은 새 버전 파일로.
-- =====================================================================

ALTER TABLE staff
    DROP INDEX idx_staff_shop_id,
    ALGORITHM = INPLACE, LOCK = NONE;
