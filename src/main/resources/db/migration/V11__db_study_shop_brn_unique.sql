-- =====================================================================
-- V11__db_study_shop_brn_unique.sql — 사업자등록번호 중복 금지를 DB가 마지막으로 보장 (DB 개선 스터디 2회차, 영역 1·4)
-- 왜: D-104(chagok-docs#349)의 중복 금지는 앱 검사(BrnDuplicateCheck)라 다른 정비소 행을 잠그지 않는다. 두 요청이 같은 번호로 동시에 오면
--     둘 다 통과한다(07 3.2 「알려진 한계」, 코드 주석 LIMIT). 07 3.2가 DB 담당 인계로 적어 둔 안을 그대로 쓴다.
-- 무엇: brn_key = NULLIF(brn, '') 생성 칼럼(VIRTUAL, 저장 공간 없음) + UNIQUE.
--   - V2 이전 정비소의 빈 값 '' 은 NULL이 되어 여러 개 허용된다(UNIQUE는 NULL을 여러 개 허용).
--   - 저장 형식이 숫자 10자리(07 3.2)라 하이픈 정규화는 서버가 이미 한다. 옛 행에 하이픈이 남아 있으면 DB는 다른 값으로 본다(아래 사전 확인).
--   - 위반(1062, 이름 uk_shop_brn_key)은 서버가 첫 검사와 같은 409 CONFLICT + fieldErrors brn으로 바꾼다(BrnDuplicateCheck.guard).
--   - Entity는 brn_key를 매핑하지 않는다(ddl-auto validate는 Entity에 있는 칼럼만 본다).
-- 적용 전 확인(운영·시연 DB): 아래가 0행이어야 한다. 행이 있으면 이 파일은 1062로 실패하고 표는 그대로다(ALTER 한 문장, 원자적).
--   SELECT NULLIF(REPLACE(REPLACE(brn, '-', ''), ' ', ''), '') k, COUNT(*), GROUP_CONCAT(id) FROM shop GROUP BY k HAVING k IS NOT NULL AND COUNT(*) > 1;
--   SELECT id, brn FROM shop WHERE brn <> '' AND brn NOT REGEXP '^[0-9]{10}$';   -- 하이픈이 남은 옛 행: 있으면 숫자만으로 고친다
--   (서버 D-104는 하이픈·공백을 뺀 숫자로 비교한다. brn은 #185 이후 숫자만 저장하지만 그 전 행·SQL로 넣은 행은 하이픈이 있을 수 있다)
--   실패하면 중복을 사람이 정리한 뒤 flyway repair → 다시 기동.
-- 온라인: VIRTUAL 칼럼 추가는 INSTANT, 그 위 보조 인덱스는 INPLACE(표 재구성 없음). shop은 정비소 수만큼이라 작다.
-- 되돌리는 방법(머지 전): ALTER TABLE shop DROP INDEX uk_shop_brn_key, DROP COLUMN brn_key;
-- 번호: V10 파일 머리 주석의 규칙과 같다. 이 파일은 develop 머지 후 고치지 않는다. 바꿀 것은 새 버전 파일로.
-- =====================================================================

ALTER TABLE shop
    ADD COLUMN brn_key VARCHAR(20) GENERATED ALWAYS AS (NULLIF(brn, '')) VIRTUAL,
    ADD CONSTRAINT uk_shop_brn_key UNIQUE (brn_key);
