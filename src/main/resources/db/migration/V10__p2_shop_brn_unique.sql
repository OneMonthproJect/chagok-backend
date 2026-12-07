-- =====================================================================
-- V10__p2_shop_brn_unique.sql — shop.brn 중복 금지의 DB 보장 (D-104 후속, chagok-docs#349)
-- 무엇: 생성 칼럼 shop.brn_key = NULLIF(brn, '') 와 UNIQUE(brn_key).
-- 왜: 앱 검사(BrnDuplicateCheck, API 32·54·68 → 409 CONFLICT)는 다른 정비소 행을 잠그지 않아서,
--     두 정비소가 같은 번호를 동시에 저장하면 둘 다 통과할 수 있다(07 3.2·08 8.14의 알려진 한계). 이 파일이 그 한계를 닫는다.
-- 승인: PM 결정 「DB 인계(결정안 5)」 승인 항목. 번호·스키마는 DB 담당(softy20)이 정한다.
--     D-73 「UNIQUE 없음」을 바꾸는 결정은 chagok-docs#349 (문서 PR은 별도).
-- 빈 값: brn = '' (V2 이전 정비소·미입력)은 brn_key 가 NULL 이라 여러 개 허용된다(UNIQUE는 NULL을 중복으로 보지 않는다).
-- 기존 행: 생성 칼럼이라 값을 채울 필요가 없다. 단, 같은 brn 이 이미 둘 이상이면 이 마이그레이션은 1062로 실패한다.
--     적용 전 점검(0행이어야 한다):
--       SELECT brn, COUNT(*) FROM shop WHERE brn <> '' GROUP BY brn HAVING COUNT(*) > 1;
--     공용·운영 DB는 없고 로컬·CI·시연 DB만 대상이다. 시연 시드 번호는 서로 다르다.
-- 앱 쪽: BrnDuplicateCheck 와 409 CONFLICT 모양은 그대로 둔다(먼저 막아 주는 쪽은 앱). Entity 는 brn_key 를 매핑하지 않는다.
-- 되돌리는 방법: (develop 머지 전) ALTER TABLE shop DROP INDEX uk_shop_brn_key, DROP COLUMN brn_key.
--     머지 뒤에는 이 파일을 고치지 않고 새 버전 파일로 바꾼다.
-- =====================================================================

ALTER TABLE shop
    ADD COLUMN brn_key VARCHAR(20) GENERATED ALWAYS AS (NULLIF(brn, '')) VIRTUAL,
    ADD CONSTRAINT uk_shop_brn_key UNIQUE (brn_key);
