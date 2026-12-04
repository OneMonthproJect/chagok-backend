-- =====================================================================
-- V10__p2_cancel_reason_contact_link.sql — 취소 사유·연락 → 예약 연결 (P2-E2 3단계, chagok-backend#233)
-- 원본: PM 승인 chagok-docs#315 issuecomment-7371973194 ⑧(취소 사유·연락↔예약 연결), 정정 7372049685,
--       지표 초안 chagok-docs#335 issuecomment-7372347228 #28·#37·#38, 3단계 계약 chagok-docs#335(이 PR과 같은 날 댓글)
--
-- ⚠️ 번호는 후보다. V8 = chagok-backend#247(재고), V9 = chagok-backend#232(사업장정보) 뒤. Flyway out-of-order가 꺼져 있어
--    이 파일은 V8·V9가 develop에 들어간 뒤에만 머지한다. 번호·칼럼은 DB 담당(softy20) 승인 뒤 확정한다.
--
-- 1. reservation.cancel_reason — 취소(API 20) 때 고르는 선택값. 고르지 않으면 NULL(「미입력」). 취소가 아니면 늘 NULL
--    (취소에서 다른 상태로 정정하면 코드가 비운다 — canceled_at과 같은 규칙). 과거 취소는 NULL 그대로(지어내지 않음).
-- 2. reservation.contact_log_id — 「예약함」 연락 기록에서 바로 등록한 예약(API 16 contactLogId)이 그 연락을 가리킨다.
--    연락 기록은 바꾸지 않는 이력이라 예약 쪽에 둔다. 연락 하나에 예약 하나(UNIQUE, NULL은 여러 개 가능).
--    같은 정비소·같은 고객·결과 RESERVED는 서버가 확인한다(정비소 격리는 서버 조회 조건, FK는 존재만 보장).
-- 기본값·인덱스 추가 없음(UNIQUE가 인덱스를 만든다). 시연 시드 변경 없음.
-- =====================================================================

ALTER TABLE reservation
    ADD COLUMN cancel_reason  VARCHAR(20) NULL,
    ADD COLUMN contact_log_id BIGINT      NULL,
    ADD CONSTRAINT ck_reservation_cancel_reason CHECK (
        cancel_reason IS NULL
        OR (status = 'CANCELED'
            AND cancel_reason IN ('CUSTOMER_SCHEDULE', 'DONE_ELSEWHERE', 'NOT_NEEDED', 'SHOP_SCHEDULE', 'OTHER'))),
    ADD CONSTRAINT uk_reservation_contact_log_id UNIQUE (contact_log_id),
    ADD CONSTRAINT fk_reservation_contact_log FOREIGN KEY (contact_log_id) REFERENCES contact_log (id);
