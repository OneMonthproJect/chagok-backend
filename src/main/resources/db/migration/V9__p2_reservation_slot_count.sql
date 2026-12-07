-- =====================================================================
-- V9__p2_reservation_slot_count.sql — 예약 소요 시간(30분 칸 수) (chagok-backend#264)
-- 무엇: reservation.slot_count — 예약 한 건이 차지하는 30분 칸의 수. 칸 하나 = 30분, 최대 6칸 = 3시간.
-- 왜: 예약 목적 항목 수에 따라 소요 시간이 달라진다. 요청 chagok-backend#259 댓글(eunjung01230).
--     소요 시간 규칙(항목 1개당 30분)·겹침 확인·칸 수 검증(1~6)·API 필드는 API 작업의 몫이다. 이 파일은 칼럼과 값 범위만 둔다.
-- 승인: PM chagok-docs#315 D-21 개정 요청 중(승인 전 머지하지 않는다). 칼럼명 slot_count·상한 6은 DB 담당(softy20)이 정했다.
-- 기존 행: 기본값 1(= 30분 한 칸, 지금까지의 예약과 같다)이라 시드·기존 예약은 바꾸지 않는다.
-- 되돌리는 방법: (develop 머지 전) ALTER TABLE reservation DROP CONSTRAINT ck_reservation_slot_count, DROP COLUMN slot_count.
--     머지 뒤에는 이 파일을 고치지 않고 새 버전 파일로 바꾼다.
-- =====================================================================

ALTER TABLE reservation
    ADD COLUMN slot_count TINYINT NOT NULL DEFAULT 1,
    ADD CONSTRAINT ck_reservation_slot_count CHECK (slot_count BETWEEN 1 AND 6);
