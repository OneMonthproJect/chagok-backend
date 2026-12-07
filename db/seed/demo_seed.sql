-- 차곡 시연 시드 (시연 전용 DB 전용)
--
-- 직접 실행하지 않는다. db/seed/run-demo-seed.sh 로만 실행한다 (DB 이름 _demo, Flyway 적용, shop 비어 있음 확인).
-- 원본: chagok-docs docs/07_data_ERD_DB설계서.md 7장 (7.1 정비소·계정, 7.2 A 고객·차량, 7.3 A 예약, 7.4 B, 7.5 기대값, 7.6 A 연락 기록)
--       파일 끝의 「서비스 사용 점검용 보강」(chagok-backend#191)은 공식 시나리오 A·B 밖에서 화면·API를 눌러 보는 점검용 데이터다
-- 구조: V1__init.sql (chagok-backend#5) + V2__p0_remaining.sql (chagok-backend#31) + V3__p1_schema.sql(staff.active·contact_log, chagok-backend#134) + V4__p1_d56_schema.sql(customer.status·anonymized_at, chagok-backend#153) + V8__p2_expansion_schema.sql(shop 사업장정보·shop_business_hours, chagok-backend#232). 이 파일은 테이블·칼럼을 만들지 않는다.
-- 규칙: db/seed/README.md
--   - DELETE·TRUNCATE·DROP·ALTER·CREATE·UPDATE 문장 없음. 다시 넣으려면 시연 DB를 새로 만든다
--   - 날짜는 모두 오늘(@today, 서울 날짜) 기준 상대값. created_at·updated_at 은 DB 기본값이 없으므로 모든 행에 직접 넣는다
--   - 시연 계정 비밀번호는 BCrypt 해시로만 넣는다 (평문 없음). password_change_required = FALSE
--   - 상태(미확인/여유/임박/도래)는 저장하지 않는다. 기록 날짜로 결과가 나온다
--   - E1(P2, chagok-backend#232): shop 대표자·운영시간 시작일·필수정보 완료 시각 + shop_business_hours 정비소별 7행(월~일 09:00~19:00, 휴게 없음). 가짜 값, 7.5 기대값은 그대로
--   - V2 칼럼: maintenance_record.updated_at(created_at 과 같은 값), 33아0008 점검 결과 CAUTION + 메모, shop.brn·shop_address(가짜 값), 진행중 예약 1건 (07 7.1~7.3)
--
-- id 순서: 빈 DB에 이 순서로 넣으면 08 JSON 예시의 id와 같다
--   shop 1 차곡카센터(A) · 2 바른카센터(B) / staff 1 owner_a · 2 mech_a · 3 owner_b
--   service_item A 1~6 · B 7~12 (기본 기준표 순서) / customer A 1~10 · B 11 / vehicle A 1~11 · B 12
--   reservation 1 78라0004 · 2 22사0007 · 3 34나0002 · 4 55차0010 · 5 90마0005 (진행중)
--
-- 07에 값이 없어 시드에서 고른 것 (💡)
--   - 정비 기록의 담당 정비사(staff_id): A 정비소 기록은 mech_a, B 정비소 기록은 owner_b
--   - 예약의 등록자(created_by_staff_id): 담당(assignee)과 같은 계정 (P0-핵심은 서버가 담당 = 등록자로 채움, 07 3.8)
--   - 정비 기록 주행거리: 07 7.2에 적힌 2건(12가0001 40,000 · 78라0004 45,000)만 넣고 나머지는 NULL
--   - 생성 시각: 정비소·계정·기준표 D-38개월, 고객·차량 D-37개월, 기록은 그 날짜 11:00, 예약은 예약일 3일 전 09:00
--
-- 기대 상태 (A 정비소, 날짜 기준, 07 7.2) — 대상 목록은 동의(Y) + 도래·임박
--   12가0001 김민수   엔진오일 도래 (점검은 기준이 아님, T12)           대상 ○
--   34나0002 이영희   엔진오일 도래, D+2일 10:00 예약                   대상 ○ 예약 있음
--   56다0003 박철수   브레이크패드 임박 (다음 정비일 D+20일)             대상 ○
--   78라0004 최지은   엔진오일 여유 (시나리오 B: 주행거리 55,000 → 도래)  대상 ×
--   90마0005 정우성   전부 미확인                                      대상 ×
--   11바0006 한가람   엔진오일 도래 (거절은 기준이 아님)                 대상 ○
--   22사0007 서민준   에어컨필터 여유 (외부 기록으로 재시작)             대상 ×
--   33아0008 윤하늘   타이어 임박 (점검 "주의"는 기준이 아님)                 대상 ○
--   44자0009 장미래   엔진오일 도래, 동의 N                             대상 × (미동의)
--   55차0010 오세훈   배터리 임박, 방문 3회                              대상 ○
--   66카0011 오세훈   전부 미확인 (한 고객 여러 차량)                    대상 ×
-- 7.5 기대값: 오늘 예약 3건, 오늘 연락할 고객 5명, 재점검 대상 6대, A 고객 27명·차량 30대 (#191 보강 뒤. 보강 전 10명·11대)
--   보강으로 더한 것(파일 끝): 정비사 +3(활성 mech_a2·mech_a3, 퇴사 mech_old) · 일반 고객 +10 · 이미 익명화된 고객 +2 ·
--   보관 기간 경과 고객 3(고예시·남예시·도예시) · 경계 1(엄직전) · 비활성 1(구휴면) · 차량 +19 · 정비 기록 +100행 ·
--   예약 +31건(지난 4주 18건·앞으로 3주 13건, 오늘 없음) · 연락 기록 +4행(전체 8행)
--   (#259 뒤 예약 +1건: 66카0011 D-6 노쇼 — 「노쇼 후 미예약」 시연용, 지난 4주 19건)
--   새 고객이 대상 목록·오늘 연락할 고객·오늘 예약 숫자를 바꾸지 않는다(동의 Y는 여유·미확인뿐, 동의 N은 목록에 안 나옴)
--   파일 끝의 「시연 시드 확장」(chagok-backend#259): A·B 약관 동의 2행 · 정비소 C(owner_c, 최초 로그인 시험용: password_change_required TRUE,
--   약관 동의 없음, 대표자·운영시간 비움, 임시 비밀번호는 BCrypt 해시만, 1234 아님) · A 재고(part 8·stock_movement 14·maintenance_part_usage 8)
--   정비소 D(5년 운영 통계용)는 GitHub에 올리지 않고 db/seed/local/ 에서 로컬로만 쓴다. 7.5 기대값은 그대로

-- 오늘(D) = 서울 날짜 (앱의 오늘과 같음). CURDATE()는 MySQL 세션 시간대를 따르므로 쓰지 않는다 (07 7장, chagok-docs#110)
SET @today = DATE(CONVERT_TZ(UTC_TIMESTAMP(), '+00:00', '+09:00'));
SET @created_shop = TIMESTAMP(@today - INTERVAL 38 MONTH, '09:00:00');
SET @created_customer = TIMESTAMP(@today - INTERVAL 37 MONTH, '09:00:00');
-- 비밀번호 1234 의 BCrypt 해시 (Spring BCryptPasswordEncoder, strength 10)
SET @pw = '$2a$10$QUr5kv6hsMYP9ugLFDe1C.KnrrOLArpOIbx/62hp2NnvvUg73AE8m';

-- ---------------------------------------------------------------------
-- 7.1 서비스 관리자 · 정비소 · 계정
-- ---------------------------------------------------------------------
INSERT INTO platform_admin (login_id, password_hash, name, created_at)
VALUES ('admin', @pw, '운영관리자', @created_shop);

-- 시드 정비소는 created_by_admin_id 가 NULL (07 3.2)
-- brn(사업자등록번호)·shop_address(주소)는 시연용 가짜 값이다. 실제 번호·주소를 쓰지 않는다 (V2, 07 3.2·7.1)
INSERT INTO shop (name, phone, brn, shop_address, status, created_by_admin_id, created_at,
                  owner_name, owner_phone, hours_effective_from, profile_completed_at)
VALUES ('차곡카센터', '02-0000-0001', '0000000001', '서울특별시 시연구 차곡로 1 (시연용)', 'ACTIVE', NULL, @created_shop,
        '박사장', '010-0000-0001', DATE(@created_shop), @created_shop);
SET @shop_a = LAST_INSERT_ID();
INSERT INTO shop_business_hours (shop_id, weekday, closed, open_time, close_time, break_start, break_end, created_at, updated_at)
VALUES (@shop_a, 'MONDAY', FALSE, '09:00:00', '19:00:00', NULL, NULL, @created_shop, @created_shop),
       (@shop_a, 'TUESDAY', FALSE, '09:00:00', '19:00:00', NULL, NULL, @created_shop, @created_shop),
       (@shop_a, 'WEDNESDAY', FALSE, '09:00:00', '19:00:00', NULL, NULL, @created_shop, @created_shop),
       (@shop_a, 'THURSDAY', FALSE, '09:00:00', '19:00:00', NULL, NULL, @created_shop, @created_shop),
       (@shop_a, 'FRIDAY', FALSE, '09:00:00', '19:00:00', NULL, NULL, @created_shop, @created_shop),
       (@shop_a, 'SATURDAY', FALSE, '09:00:00', '19:00:00', NULL, NULL, @created_shop, @created_shop),
       (@shop_a, 'SUNDAY', FALSE, '09:00:00', '19:00:00', NULL, NULL, @created_shop, @created_shop);
INSERT INTO shop (name, phone, brn, shop_address, status, created_by_admin_id, created_at,
                  owner_name, owner_phone, hours_effective_from, profile_completed_at)
VALUES ('바른카센터', '02-0000-0002', '0000000002', '서울특별시 시연구 바른로 2 (시연용)', 'ACTIVE', NULL, @created_shop,
        '최사장', '010-0000-0002', DATE(@created_shop), @created_shop);
SET @shop_b = LAST_INSERT_ID();
INSERT INTO shop_business_hours (shop_id, weekday, closed, open_time, close_time, break_start, break_end, created_at, updated_at)
VALUES (@shop_b, 'MONDAY', FALSE, '09:00:00', '19:00:00', NULL, NULL, @created_shop, @created_shop),
       (@shop_b, 'TUESDAY', FALSE, '09:00:00', '19:00:00', NULL, NULL, @created_shop, @created_shop),
       (@shop_b, 'WEDNESDAY', FALSE, '09:00:00', '19:00:00', NULL, NULL, @created_shop, @created_shop),
       (@shop_b, 'THURSDAY', FALSE, '09:00:00', '19:00:00', NULL, NULL, @created_shop, @created_shop),
       (@shop_b, 'FRIDAY', FALSE, '09:00:00', '19:00:00', NULL, NULL, @created_shop, @created_shop),
       (@shop_b, 'SATURDAY', FALSE, '09:00:00', '19:00:00', NULL, NULL, @created_shop, @created_shop),
       (@shop_b, 'SUNDAY', FALSE, '09:00:00', '19:00:00', NULL, NULL, @created_shop, @created_shop);

INSERT INTO staff (shop_id, login_id, password_hash, name, role, password_change_required, created_at)
VALUES (@shop_a, 'owner_a', @pw, '박사장', 'OWNER', FALSE, @created_shop);
SET @owner_a = LAST_INSERT_ID();
INSERT INTO staff (shop_id, login_id, password_hash, name, role, password_change_required, created_at)
VALUES (@shop_a, 'mech_a', @pw, '김정비', 'MECHANIC', FALSE, @created_shop);
SET @mech_a = LAST_INSERT_ID();
INSERT INTO staff (shop_id, login_id, password_hash, name, role, password_change_required, created_at)
VALUES (@shop_b, 'owner_b', @pw, '최사장', 'OWNER', FALSE, @created_shop);
SET @owner_b = LAST_INSERT_ID();

-- ---------------------------------------------------------------------
-- 기본 기준표 (07 3.6, D-01) — 정비소마다 6행 (07 6.1: 시드가 정비소마다 넣는다)
-- ---------------------------------------------------------------------
INSERT INTO service_item (shop_id, code, name, cycle_months, cycle_km, active, sort_order, created_at)
VALUES (@shop_a, 'ENGINE_OIL', '엔진오일', 6, 10000, TRUE, 1, @created_shop);
SET @a_engine_oil = LAST_INSERT_ID();
INSERT INTO service_item (shop_id, code, name, cycle_months, cycle_km, active, sort_order, created_at)
VALUES (@shop_a, 'AIR_CLEANER', '에어클리너', 12, 15000, TRUE, 2, @created_shop);
SET @a_air_cleaner = LAST_INSERT_ID();
INSERT INTO service_item (shop_id, code, name, cycle_months, cycle_km, active, sort_order, created_at)
VALUES (@shop_a, 'AC_FILTER', '에어컨필터', 6, 10000, TRUE, 3, @created_shop);
SET @a_ac_filter = LAST_INSERT_ID();
INSERT INTO service_item (shop_id, code, name, cycle_months, cycle_km, active, sort_order, created_at)
VALUES (@shop_a, 'BRAKE_PAD', '브레이크패드', 12, 20000, TRUE, 4, @created_shop);
SET @a_brake_pad = LAST_INSERT_ID();
INSERT INTO service_item (shop_id, code, name, cycle_months, cycle_km, active, sort_order, created_at)
VALUES (@shop_a, 'TIRE', '타이어 상태 점검', 6, 10000, TRUE, 5, @created_shop);
SET @a_tire = LAST_INSERT_ID();
INSERT INTO service_item (shop_id, code, name, cycle_months, cycle_km, active, sort_order, created_at)
VALUES (@shop_a, 'BATTERY', '배터리', 36, 60000, TRUE, 6, @created_shop);
SET @a_battery = LAST_INSERT_ID();

INSERT INTO service_item (shop_id, code, name, cycle_months, cycle_km, active, sort_order, created_at)
VALUES (@shop_b, 'ENGINE_OIL', '엔진오일', 6, 10000, TRUE, 1, @created_shop);
SET @b_engine_oil = LAST_INSERT_ID();
INSERT INTO service_item (shop_id, code, name, cycle_months, cycle_km, active, sort_order, created_at)
VALUES (@shop_b, 'AIR_CLEANER', '에어클리너', 12, 15000, TRUE, 2, @created_shop);
INSERT INTO service_item (shop_id, code, name, cycle_months, cycle_km, active, sort_order, created_at)
VALUES (@shop_b, 'AC_FILTER', '에어컨필터', 6, 10000, TRUE, 3, @created_shop);
INSERT INTO service_item (shop_id, code, name, cycle_months, cycle_km, active, sort_order, created_at)
VALUES (@shop_b, 'BRAKE_PAD', '브레이크패드', 12, 20000, TRUE, 4, @created_shop);
INSERT INTO service_item (shop_id, code, name, cycle_months, cycle_km, active, sort_order, created_at)
VALUES (@shop_b, 'TIRE', '타이어 상태 점검', 6, 10000, TRUE, 5, @created_shop);
INSERT INTO service_item (shop_id, code, name, cycle_months, cycle_km, active, sort_order, created_at)
VALUES (@shop_b, 'BATTERY', '배터리', 36, 60000, TRUE, 6, @created_shop);

-- ---------------------------------------------------------------------
-- 7.2 A 정비소 고객 10명 (전화번호는 가짜임이 드러나는 값, 장미래만 동의 N)
-- ---------------------------------------------------------------------
INSERT INTO customer (shop_id, name, phone, consent, created_at, updated_at)
VALUES (@shop_a, '김민수', '010-0000-0001', TRUE, @created_customer, @created_customer);
SET @c_kim = LAST_INSERT_ID();
INSERT INTO customer (shop_id, name, phone, consent, created_at, updated_at)
VALUES (@shop_a, '이영희', '010-0000-0002', TRUE, @created_customer, @created_customer);
SET @c_lee = LAST_INSERT_ID();
INSERT INTO customer (shop_id, name, phone, consent, created_at, updated_at)
VALUES (@shop_a, '박철수', '010-0000-0003', TRUE, @created_customer, @created_customer);
SET @c_park = LAST_INSERT_ID();
INSERT INTO customer (shop_id, name, phone, consent, created_at, updated_at)
VALUES (@shop_a, '최지은', '010-0000-0004', TRUE, @created_customer, @created_customer);
SET @c_choi = LAST_INSERT_ID();
INSERT INTO customer (shop_id, name, phone, consent, created_at, updated_at)
VALUES (@shop_a, '정우성', '010-0000-0005', TRUE, @created_customer, @created_customer);
SET @c_jung = LAST_INSERT_ID();
INSERT INTO customer (shop_id, name, phone, consent, created_at, updated_at)
VALUES (@shop_a, '한가람', '010-0000-0006', TRUE, @created_customer, @created_customer);
SET @c_han = LAST_INSERT_ID();
INSERT INTO customer (shop_id, name, phone, consent, created_at, updated_at)
VALUES (@shop_a, '서민준', '010-0000-0007', TRUE, @created_customer, @created_customer);
SET @c_seo = LAST_INSERT_ID();
INSERT INTO customer (shop_id, name, phone, consent, created_at, updated_at)
VALUES (@shop_a, '윤하늘', '010-0000-0008', TRUE, @created_customer, @created_customer);
SET @c_yoon = LAST_INSERT_ID();
INSERT INTO customer (shop_id, name, phone, consent, created_at, updated_at)
VALUES (@shop_a, '장미래', '010-0000-0009', FALSE, @created_customer, @created_customer);
SET @c_jang = LAST_INSERT_ID();
INSERT INTO customer (shop_id, name, phone, consent, created_at, updated_at)
VALUES (@shop_a, '오세훈', '010-0000-0010', TRUE, @created_customer, @created_customer);
SET @c_oh = LAST_INSERT_ID();

-- ---------------------------------------------------------------------
-- 7.2 A 정비소 차량 11대 (차종은 모두 값 있음 D-58, 연식·최근 주행거리는 07 7.2 표)
-- ---------------------------------------------------------------------
INSERT INTO vehicle (shop_id, customer_id, plate_number, model, model_year, latest_mileage, created_at, updated_at)
VALUES (@shop_a, @c_kim, '12가0001', '아반떼', 2019, 40000, @created_customer, @created_customer);
SET @v_12ga = LAST_INSERT_ID();
INSERT INTO vehicle (shop_id, customer_id, plate_number, model, model_year, latest_mileage, created_at, updated_at)
VALUES (@shop_a, @c_lee, '34나0002', '쏘나타', 2018, 60000, @created_customer, @created_customer);
SET @v_34na = LAST_INSERT_ID();
INSERT INTO vehicle (shop_id, customer_id, plate_number, model, model_year, latest_mileage, created_at, updated_at)
VALUES (@shop_a, @c_park, '56다0003', '그랜저', 2017, 80000, @created_customer, @created_customer);
SET @v_56da = LAST_INSERT_ID();
INSERT INTO vehicle (shop_id, customer_id, plate_number, model, model_year, latest_mileage, created_at, updated_at)
VALUES (@shop_a, @c_choi, '78라0004', 'K5', 2020, 45000, @created_customer, @created_customer);
SET @v_78ra = LAST_INSERT_ID();
-- 주행거리 없음 → "정비 시작 때 입력" 확인용
INSERT INTO vehicle (shop_id, customer_id, plate_number, model, model_year, latest_mileage, created_at, updated_at)
VALUES (@shop_a, @c_jung, '90마0005', '아반떼', 2019, NULL, @created_customer, @created_customer);
SET @v_90ma = LAST_INSERT_ID();
INSERT INTO vehicle (shop_id, customer_id, plate_number, model, model_year, latest_mileage, created_at, updated_at)
VALUES (@shop_a, @c_han, '11바0006', '투싼', 2016, 70000, @created_customer, @created_customer);
SET @v_11ba = LAST_INSERT_ID();
INSERT INTO vehicle (shop_id, customer_id, plate_number, model, model_year, latest_mileage, created_at, updated_at)
VALUES (@shop_a, @c_seo, '22사0007', '쏘렌토', 2018, 55000, @created_customer, @created_customer);
SET @v_22sa = LAST_INSERT_ID();
INSERT INTO vehicle (shop_id, customer_id, plate_number, model, model_year, latest_mileage, created_at, updated_at)
VALUES (@shop_a, @c_yoon, '33아0008', '스포티지', 2021, 30000, @created_customer, @created_customer);
SET @v_33a = LAST_INSERT_ID();
INSERT INTO vehicle (shop_id, customer_id, plate_number, model, model_year, latest_mileage, created_at, updated_at)
VALUES (@shop_a, @c_jang, '44자0009', '아반떼', 2015, 90000, @created_customer, @created_customer);
SET @v_44ja = LAST_INSERT_ID();
INSERT INTO vehicle (shop_id, customer_id, plate_number, model, model_year, latest_mileage, created_at, updated_at)
VALUES (@shop_a, @c_oh, '55차0010', '쏘나타', 2018, 97000, @created_customer, @created_customer);
SET @v_55cha = LAST_INSERT_ID();
-- 한 고객 여러 차량 + 연식·주행거리 없음 확인용
INSERT INTO vehicle (shop_id, customer_id, plate_number, model, model_year, latest_mileage, created_at, updated_at)
VALUES (@shop_a, @c_oh, '66카0011', 'K3', NULL, NULL, @created_customer, @created_customer);
SET @v_66ka = LAST_INSERT_ID();

-- ---------------------------------------------------------------------
-- 7.4 B 정비소 — A와 같은 차량번호 12가0001 (격리 확인 X1·X2·X7)
-- ---------------------------------------------------------------------
INSERT INTO customer (shop_id, name, phone, consent, created_at, updated_at)
VALUES (@shop_b, '강동원', '010-0000-0101', TRUE, @created_customer, @created_customer);
SET @c_kang = LAST_INSERT_ID();
INSERT INTO vehicle (shop_id, customer_id, plate_number, model, model_year, latest_mileage, created_at, updated_at)
VALUES (@shop_b, @c_kang, '12가0001', '아반떼', NULL, NULL, @created_customer, @created_customer);
SET @v_b_12ga = LAST_INSERT_ID();

-- ---------------------------------------------------------------------
-- 정비 기록 (07 7.2·7.4). 항목마다 1행, 같은 방문은 같은 visit_key. 외부(EXTERNAL)만 출처가 고객 진술
-- ---------------------------------------------------------------------
-- 12가0001: 엔진오일 교체 D-6M-7d (40,000km), 엔진오일 점검 D-2M → 엔진오일 도래
SET @d = @today - INTERVAL 6 MONTH - INTERVAL 7 DAY;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_12ga, @a_engine_oil, '5eed0000-0000-4000-8000-000000000001', @d, 40000, 'REPLACE', 'SHOP', @mech_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
SET @d = @today - INTERVAL 2 MONTH;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_12ga, @a_engine_oil, '5eed0000-0000-4000-8000-000000000002', @d, NULL, 'INSPECT', 'SHOP', @mech_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));

-- 34나0002: 엔진오일 교체 D-6M-10d → 엔진오일 도래 (D+2일 예약 있음)
SET @d = @today - INTERVAL 6 MONTH - INTERVAL 10 DAY;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_34na, @a_engine_oil, '5eed0000-0000-4000-8000-000000000003', @d, NULL, 'REPLACE', 'SHOP', @mech_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));

-- 56다0003: 브레이크패드 교체 D-12M+20d → 브레이크패드 임박 (다음 정비일 D+20일)
SET @d = @today - INTERVAL 12 MONTH + INTERVAL 20 DAY;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_56da, @a_brake_pad, '5eed0000-0000-4000-8000-000000000004', @d, NULL, 'REPLACE', 'SHOP', @mech_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));

-- 78라0004: 엔진오일 교체 D-2M (45,000km) → 엔진오일 여유. 시나리오 B: 방문 주행거리 55,000 입력 → 도래 (T8)
SET @d = @today - INTERVAL 2 MONTH;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_78ra, @a_engine_oil, '5eed0000-0000-4000-8000-000000000005', @d, 45000, 'REPLACE', 'SHOP', @mech_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));

-- 90마0005: 기록 없음 → 전부 미확인 (T1)

-- 11바0006: 엔진오일 교체 D-8M, 엔진오일 거절 D-1M → 엔진오일 도래 (거절은 주기를 다시 시작하지 않음)
SET @d = @today - INTERVAL 8 MONTH;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_11ba, @a_engine_oil, '5eed0000-0000-4000-8000-000000000006', @d, NULL, 'REPLACE', 'SHOP', @mech_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
SET @d = @today - INTERVAL 1 MONTH;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_11ba, @a_engine_oil, '5eed0000-0000-4000-8000-000000000007', @d, NULL, 'DECLINE', 'SHOP', @mech_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));

-- 22사0007: 에어컨필터 교체 D-13M, 에어컨필터 외부 D-1M (고객 진술) → 에어컨필터 여유 (외부로 재시작)
SET @d = @today - INTERVAL 13 MONTH;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_22sa, @a_ac_filter, '5eed0000-0000-4000-8000-000000000008', @d, NULL, 'REPLACE', 'SHOP', @mech_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
SET @d = @today - INTERVAL 1 MONTH;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_22sa, @a_ac_filter, '5eed0000-0000-4000-8000-000000000009', @d, NULL, 'EXTERNAL', 'CUSTOMER_STATEMENT', @mech_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));

-- 33아0008: 타이어 교체 D-6M+20d, 타이어 점검 D-2M(결과 "주의" + 메모) → 타이어 임박 (점검은 기준이 아님)
SET @d = @today - INTERVAL 6 MONTH + INTERVAL 20 DAY;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_33a, @a_tire, '5eed0000-0000-4000-8000-000000000010', @d, NULL, 'REPLACE', 'SHOP', @mech_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
SET @d = @today - INTERVAL 2 MONTH;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_33a, @a_tire, '5eed0000-0000-4000-8000-000000000011', @d, NULL, 'INSPECT', 'CAUTION', 'SHOP', @mech_a, '타이어 트레드 마모 진행, 다음 방문 때 교체 권장', TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));

-- 44자0009: 엔진오일 교체 D-7M → 엔진오일 도래, 동의 N이라 대상 목록에 없음
SET @d = @today - INTERVAL 7 MONTH;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_44ja, @a_engine_oil, '5eed0000-0000-4000-8000-000000000012', @d, NULL, 'REPLACE', 'SHOP', @mech_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));

-- 55차0010: 배터리 교체 D-36M+20d, 에어클리너·에어컨필터 교체 D-3M (같은 방문), 엔진오일 교체 D-1M → 배터리 임박, 방문 3회
SET @d = @today - INTERVAL 36 MONTH + INTERVAL 20 DAY;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_55cha, @a_battery, '5eed0000-0000-4000-8000-000000000013', @d, NULL, 'REPLACE', 'SHOP', @mech_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
SET @d = @today - INTERVAL 3 MONTH;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_55cha, @a_air_cleaner, '5eed0000-0000-4000-8000-000000000014', @d, NULL, 'REPLACE', 'SHOP', @mech_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_55cha, @a_ac_filter, '5eed0000-0000-4000-8000-000000000014', @d, NULL, 'REPLACE', 'SHOP', @mech_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
SET @d = @today - INTERVAL 1 MONTH;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_55cha, @a_engine_oil, '5eed0000-0000-4000-8000-000000000015', @d, NULL, 'REPLACE', 'SHOP', @mech_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));

-- 66카0011: 기록 없음 → 전부 미확인

-- B 정비소 12가0001: 엔진오일 교체 D-7M (A에서는 보이지 않아야 함)
SET @d = @today - INTERVAL 7 MONTH;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_b, @v_b_12ga, @b_engine_oil, '5eed0000-0000-4000-8000-000000000016', @d, NULL, 'REPLACE', 'SHOP', @owner_b, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));

-- ---------------------------------------------------------------------
-- 7.3 A 정비소 예약 5건 (30분 단위·초 00, RESERVED 4건 + IN_PROGRESS 1건 — V2). 담당 = 등록자
-- ---------------------------------------------------------------------
-- 1) 78라0004 오늘 10:00, 엔진오일, 담당 mech_a — 오늘 예약, 시나리오 B 시작점
SET @at = TIMESTAMP(@today, '10:00:00');
INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, purpose_other, purpose_memo, assignee_staff_id, created_by_staff_id, version, created_at, updated_at)
VALUES (@shop_a, @v_78ra, @at, 'RESERVED', FALSE, NULL, @mech_a, @mech_a, 0,
        TIMESTAMP(DATE(@at) - INTERVAL 3 DAY, '09:00:00'), TIMESTAMP(DATE(@at) - INTERVAL 3 DAY, '09:00:00'));
SET @r1 = LAST_INSERT_ID();
INSERT INTO reservation_item (shop_id, reservation_id, service_item_id, created_at)
VALUES (@shop_a, @r1, @a_engine_oil, TIMESTAMP(DATE(@at) - INTERVAL 3 DAY, '09:00:00'));

-- 2) 22사0007 오늘 14:30, 기타 + 메모 "에어컨 냄새", 담당 owner_a — 오늘 예약
SET @at = TIMESTAMP(@today, '14:30:00');
INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, purpose_other, purpose_memo, assignee_staff_id, created_by_staff_id, version, created_at, updated_at)
VALUES (@shop_a, @v_22sa, @at, 'RESERVED', TRUE, '에어컨 냄새', @owner_a, @owner_a, 0,
        TIMESTAMP(DATE(@at) - INTERVAL 3 DAY, '09:00:00'), TIMESTAMP(DATE(@at) - INTERVAL 3 DAY, '09:00:00'));

-- 3) 34나0002 D+2일 10:00, 엔진오일, 담당 mech_a — 대상 목록 "예약 있음"
SET @at = TIMESTAMP(@today + INTERVAL 2 DAY, '10:00:00');
INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, purpose_other, purpose_memo, assignee_staff_id, created_by_staff_id, version, created_at, updated_at)
VALUES (@shop_a, @v_34na, @at, 'RESERVED', FALSE, NULL, @mech_a, @mech_a, 0,
        TIMESTAMP(DATE(@at) - INTERVAL 3 DAY, '09:00:00'), TIMESTAMP(DATE(@at) - INTERVAL 3 DAY, '09:00:00'));
SET @r3 = LAST_INSERT_ID();
INSERT INTO reservation_item (shop_id, reservation_id, service_item_id, created_at)
VALUES (@shop_a, @r3, @a_engine_oil, TIMESTAMP(DATE(@at) - INTERVAL 3 DAY, '09:00:00'));

-- 4) 55차0010 어제 15:00, 배터리, 담당 owner_a — 처리 필요 (D-23), "예약 있음"으로 세지 않음
SET @at = TIMESTAMP(@today - INTERVAL 1 DAY, '15:00:00');
INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, purpose_other, purpose_memo, assignee_staff_id, created_by_staff_id, version, created_at, updated_at)
VALUES (@shop_a, @v_55cha, @at, 'RESERVED', FALSE, NULL, @owner_a, @owner_a, 0,
        TIMESTAMP(DATE(@at) - INTERVAL 3 DAY, '09:00:00'), TIMESTAMP(DATE(@at) - INTERVAL 3 DAY, '09:00:00'));
SET @r4 = LAST_INSERT_ID();
INSERT INTO reservation_item (shop_id, reservation_id, service_item_id, created_at)
VALUES (@shop_a, @r4, @a_battery, TIMESTAMP(DATE(@at) - INTERVAL 3 DAY, '09:00:00'));

-- 5) 90마0005 오늘 09:00, 엔진오일, 담당 mech_a, 상태 진행중(IN_PROGRESS, V2) — 오늘 예약 3건째 (홈 "오늘 예약"·캘린더 건수는 취소만 뺀다)
--    90마0005는 재점검 대상이 아니라 "연락할 고객 5명"·"대상 6대"는 그대로. mech_a의 10:00 예약과 시각이 겹치지 않는다
SET @at = TIMESTAMP(@today, '09:00:00');
INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, purpose_other, purpose_memo, assignee_staff_id, created_by_staff_id, version, created_at, updated_at)
VALUES (@shop_a, @v_90ma, @at, 'IN_PROGRESS', FALSE, NULL, @mech_a, @mech_a, 0,
        TIMESTAMP(DATE(@at) - INTERVAL 3 DAY, '09:00:00'), TIMESTAMP(DATE(@at) - INTERVAL 3 DAY, '09:00:00'));
SET @r5 = LAST_INSERT_ID();
INSERT INTO reservation_item (shop_id, reservation_id, service_item_id, created_at)
VALUES (@shop_a, @r5, @a_engine_oil, TIMESTAMP(DATE(@at) - INTERVAL 3 DAY, '09:00:00'));

-- ---------------------------------------------------------------------
-- 7.6 A 정비소 연락 기록 4행 (P1, V3 contact_log — chagok-backend#138, 07 4.3·7.6)
--     시드를 실행하는 DB는 V3까지 적용된 시연 DB다. 연락일은 오늘(@today) 기준 상대값, 11:00. created_at 은 contacted_at 과 같은 값.
--     "연락함(날짜)" 꼬리표는 30일 이내의 가장 최근 기록이라 D-30 경계에서 1주 이상 떨어뜨렸다.
--     대상 판정에는 쓰지 않으므로 7.5 기대값(연락할 고객 5명·대상 6대)은 바뀌지 않는다. 이영희·윤하늘은 시연 중 직접 기록한다.
-- ---------------------------------------------------------------------
-- 김민수 연락함 D-3일(mech_a) — 「연락함(날짜)」 꼬리표
INSERT INTO contact_log (shop_id, customer_id, result, memo, contacted_at, staff_id, created_at)
VALUES (@shop_a, @c_kim, 'CONTACTED', NULL,
        TIMESTAMP(@today - INTERVAL 3 DAY, '11:00:00'), @mech_a, TIMESTAMP(@today - INTERVAL 3 DAY, '11:00:00'));
-- 박철수 부재 D-10일(owner_a) — 꼬리표
INSERT INTO contact_log (shop_id, customer_id, result, memo, contacted_at, staff_id, created_at)
VALUES (@shop_a, @c_park, 'ABSENT', NULL,
        TIMESTAMP(@today - INTERVAL 10 DAY, '11:00:00'), @owner_a, TIMESTAMP(@today - INTERVAL 10 DAY, '11:00:00'));
-- 한가람 연락 거부 D-5일(owner_a), 메모 💡 — 꼬리표만 남는다. 동의는 Y 그대로(자동 해제 아님, 05 POL-112)
INSERT INTO contact_log (shop_id, customer_id, result, memo, contacted_at, staff_id, created_at)
VALUES (@shop_a, @c_han, 'REFUSED', '수신 거부 요청(시연용)',
        TIMESTAMP(@today - INTERVAL 5 DAY, '11:00:00'), @owner_a, TIMESTAMP(@today - INTERVAL 5 DAY, '11:00:00'));
-- 오세훈 이미 정비함 D-45일(mech_a) — 30일이 지나 꼬리표 없음
INSERT INTO contact_log (shop_id, customer_id, result, memo, contacted_at, staff_id, created_at)
VALUES (@shop_a, @c_oh, 'ALREADY_DONE', NULL,
        TIMESTAMP(@today - INTERVAL 45 DAY, '11:00:00'), @mech_a, TIMESTAMP(@today - INTERVAL 45 DAY, '11:00:00'));

-- =====================================================================
-- 서비스 사용 점검용 보강 (chagok-backend#191, 07 7.1~7.3·7.5·7.6)
--   공식 시연 시나리오 A·B와 7.5 기대값(오늘 예약 3건·오늘 연락할 고객 5명·재점검 대상 6대)은 그대로다.
--   위의 기존 행·id는 바꾸지 않고 아래 행만 뒤에 더한다 (UPDATE·DELETE 없음, 최종 상태를 바로 INSERT).
--   새 고객은 동의 Y면 모든 항목이 여유·미확인이고, 동의 N이면 도래·임박이 있어도 대상 목록에 나오지 않는다.
--   오늘(@today) 예약은 더하지 않는다. 지난 4주(완료·취소·노쇼)와 앞으로 3주(예약)를 채운다.
--   id: staff 4 mech_a2 · 5 mech_a3 · 6 mech_old(퇴사, active FALSE) / customer 12~28 / vehicle 13~31
-- =====================================================================

-- ---------------------------------------------------------------------
-- 정비사 +3 (07 7.1): 활성 2명 + 퇴사자 1명. 비밀번호는 시연 계정과 같은 1234 해시
--   퇴사자(mech_old)는 active = FALSE: 로그인하면 403 ACCOUNT_INACTIVE, 담당 후보(36)에서 빠지고
--   과거 예약·정비 기록의 담당 이름만 남는다. 담당 유효 예약은 없다(있으면 비활성화 50이 409로 막는다)
-- ---------------------------------------------------------------------
INSERT INTO staff (shop_id, login_id, password_hash, name, role, password_change_required, active, created_at)
VALUES (@shop_a, 'mech_a2', @pw, '이정비', 'MECHANIC', FALSE, TRUE, @created_shop);
SET @mech_a2 = LAST_INSERT_ID();
INSERT INTO staff (shop_id, login_id, password_hash, name, role, password_change_required, active, created_at)
VALUES (@shop_a, 'mech_a3', @pw, '정정비', 'MECHANIC', FALSE, TRUE, @created_shop);
SET @mech_a3 = LAST_INSERT_ID();
INSERT INTO staff (shop_id, login_id, password_hash, name, role, password_change_required, active, created_at)
VALUES (@shop_a, 'mech_old', @pw, '이퇴사', 'MECHANIC', FALSE, FALSE, @created_shop);
SET @mech_old = LAST_INSERT_ID();

-- ---------------------------------------------------------------------
-- 일반 고객 10명·차량 12대·정비 이력 (동의 Y 8명은 여유·미확인뿐이라 대상 목록에 없다. 동의 N 2명은 도래·임박이 있어도 목록에 없다)
--   홍지안(방문 없는 새 고객), 신하린(최근 등록·방문 1회), 문서연·권태오(차량 2대)
--   정비 기록은 모두 주행거리 NULL(주행거리 환산이 상태를 바꾸지 않게), 외부(고객 진술) 1건 조현우
-- ---------------------------------------------------------------------
INSERT INTO customer (shop_id, name, phone, consent, status, anonymized_at, created_at, updated_at)
VALUES (@shop_a, '송지훈', '010-0000-0011', TRUE, 'ACTIVE', NULL, TIMESTAMP(@today - INTERVAL 9 MONTH - INTERVAL 4 DAY, '09:00:00'), TIMESTAMP(@today - INTERVAL 9 MONTH - INTERVAL 4 DAY, '09:00:00'));
SET @c_r1 = LAST_INSERT_ID();
INSERT INTO vehicle (shop_id, customer_id, plate_number, model, model_year, latest_mileage, created_at, updated_at)
VALUES (@shop_a, @c_r1, '31가1001', '싼타페', 2020, 52000, TIMESTAMP(@today - INTERVAL 9 MONTH - INTERVAL 1 DAY, '09:00:00'), TIMESTAMP(@today - INTERVAL 9 MONTH - INTERVAL 1 DAY, '09:00:00'));
SET @v_v1 = LAST_INSERT_ID();
SET @d = @today - INTERVAL 9 MONTH;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_v1, @a_brake_pad, '5eed0000-0000-4000-8000-000000000017', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_old, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_v1, @a_engine_oil, '5eed0000-0000-4000-8000-000000000017', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_old, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
SET @d = @today - INTERVAL 5 MONTH - INTERVAL 12 DAY;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_v1, @a_air_cleaner, '5eed0000-0000-4000-8000-000000000018', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a2, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
SET @d = @today - INTERVAL 2 MONTH - INTERVAL 10 DAY;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_v1, @a_engine_oil, '5eed0000-0000-4000-8000-000000000019', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a3, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_v1, @a_ac_filter, '5eed0000-0000-4000-8000-000000000019', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a3, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_v1, @a_tire, '5eed0000-0000-4000-8000-000000000019', @d, NULL, 'INSPECT', 'GOOD', 'SHOP', @mech_a3, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
SET @d = @today - INTERVAL 26 DAY;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_v1, @a_battery, '5eed0000-0000-4000-8000-000000000020', @d, NULL, 'INSPECT', 'GOOD', 'SHOP', @mech_old, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
SET @d = @today - INTERVAL 4 DAY;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_v1, @a_ac_filter, '5eed0000-0000-4000-8000-000000000021', @d, NULL, 'INSPECT', 'GOOD', 'SHOP', @mech_a3, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
INSERT INTO customer (shop_id, name, phone, consent, status, anonymized_at, created_at, updated_at)
VALUES (@shop_a, '문서연', '010-0000-0012', TRUE, 'ACTIVE', NULL, TIMESTAMP(@today - INTERVAL 11 MONTH - INTERVAL 4 DAY, '09:00:00'), TIMESTAMP(@today - INTERVAL 11 MONTH - INTERVAL 4 DAY, '09:00:00'));
SET @c_r2 = LAST_INSERT_ID();
INSERT INTO vehicle (shop_id, customer_id, plate_number, model, model_year, latest_mileage, created_at, updated_at)
VALUES (@shop_a, @c_r2, '32나1002', '아반떼', 2021, 38000, TIMESTAMP(@today - INTERVAL 11 MONTH - INTERVAL 1 DAY, '09:00:00'), TIMESTAMP(@today - INTERVAL 11 MONTH - INTERVAL 1 DAY, '09:00:00'));
SET @v_v2 = LAST_INSERT_ID();
SET @d = @today - INTERVAL 11 MONTH;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_v2, @a_engine_oil, '5eed0000-0000-4000-8000-000000000022', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_v2, @a_tire, '5eed0000-0000-4000-8000-000000000022', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_v2, @a_ac_filter, '5eed0000-0000-4000-8000-000000000022', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
SET @d = @today - INTERVAL 6 MONTH - INTERVAL 5 DAY;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_v2, @a_engine_oil, '5eed0000-0000-4000-8000-000000000023', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_old, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_v2, @a_brake_pad, '5eed0000-0000-4000-8000-000000000023', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_old, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
SET @d = @today - INTERVAL 2 MONTH - INTERVAL 20 DAY;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_v2, @a_engine_oil, '5eed0000-0000-4000-8000-000000000024', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a2, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_v2, @a_tire, '5eed0000-0000-4000-8000-000000000024', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a2, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_v2, @a_ac_filter, '5eed0000-0000-4000-8000-000000000024', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a2, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_v2, @a_air_cleaner, '5eed0000-0000-4000-8000-000000000024', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a2, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
SET @d = @today - INTERVAL 19 DAY;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_v2, @a_battery, '5eed0000-0000-4000-8000-000000000025', @d, NULL, 'INSPECT', 'CAUTION', 'SHOP', @mech_a3, '배터리 단자 부식 흔적, 다음 방문 때 재확인', TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
INSERT INTO vehicle (shop_id, customer_id, plate_number, model, model_year, latest_mileage, created_at, updated_at)
VALUES (@shop_a, @c_r2, '33다1003', '캐스퍼', 2023, 12000, TIMESTAMP(@today - INTERVAL 1 MONTH - INTERVAL 16 DAY, '09:00:00'), TIMESTAMP(@today - INTERVAL 1 MONTH - INTERVAL 16 DAY, '09:00:00'));
SET @v_v3 = LAST_INSERT_ID();
SET @d = @today - INTERVAL 1 MONTH - INTERVAL 15 DAY;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_v3, @a_engine_oil, '5eed0000-0000-4000-8000-000000000026', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_v3, @a_tire, '5eed0000-0000-4000-8000-000000000026', @d, NULL, 'INSPECT', 'GOOD', 'SHOP', @mech_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
SET @d = @today - INTERVAL 24 DAY;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_v3, @a_ac_filter, '5eed0000-0000-4000-8000-000000000027', @d, NULL, 'INSPECT', 'GOOD', 'SHOP', @mech_old, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
INSERT INTO customer (shop_id, name, phone, consent, status, anonymized_at, created_at, updated_at)
VALUES (@shop_a, '배도윤', '010-0000-0013', TRUE, 'ACTIVE', NULL, TIMESTAMP(@today - INTERVAL 13 MONTH - INTERVAL 4 DAY, '09:00:00'), TIMESTAMP(@today - INTERVAL 13 MONTH - INTERVAL 4 DAY, '09:00:00'));
SET @c_r3 = LAST_INSERT_ID();
INSERT INTO vehicle (shop_id, customer_id, plate_number, model, model_year, latest_mileage, created_at, updated_at)
VALUES (@shop_a, @c_r3, '34라1004', 'K5', 2019, 71000, TIMESTAMP(@today - INTERVAL 13 MONTH - INTERVAL 1 DAY, '09:00:00'), TIMESTAMP(@today - INTERVAL 13 MONTH - INTERVAL 1 DAY, '09:00:00'));
SET @v_v4 = LAST_INSERT_ID();
SET @d = @today - INTERVAL 13 MONTH;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_v4, @a_engine_oil, '5eed0000-0000-4000-8000-000000000028', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_old, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_v4, @a_tire, '5eed0000-0000-4000-8000-000000000028', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_old, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
SET @d = @today - INTERVAL 7 MONTH - INTERVAL 10 DAY;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_v4, @a_air_cleaner, '5eed0000-0000-4000-8000-000000000029', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a2, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_v4, @a_brake_pad, '5eed0000-0000-4000-8000-000000000029', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a2, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_v4, @a_engine_oil, '5eed0000-0000-4000-8000-000000000029', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a2, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
SET @d = @today - INTERVAL 2 MONTH - INTERVAL 2 DAY;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_v4, @a_engine_oil, '5eed0000-0000-4000-8000-000000000030', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a3, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_v4, @a_tire, '5eed0000-0000-4000-8000-000000000030', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a3, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_v4, @a_ac_filter, '5eed0000-0000-4000-8000-000000000030', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a3, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
SET @d = @today - INTERVAL 14 DAY;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_v4, @a_battery, '5eed0000-0000-4000-8000-000000000031', @d, NULL, 'DECLINE', NULL, 'SHOP', @mech_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
INSERT INTO customer (shop_id, name, phone, consent, status, anonymized_at, created_at, updated_at)
VALUES (@shop_a, '신하린', '010-0000-0014', TRUE, 'ACTIVE', NULL, TIMESTAMP(@today - INTERVAL 12 DAY, '09:00:00'), TIMESTAMP(@today - INTERVAL 12 DAY, '09:00:00'));
SET @c_r4 = LAST_INSERT_ID();
INSERT INTO vehicle (shop_id, customer_id, plate_number, model, model_year, latest_mileage, created_at, updated_at)
VALUES (@shop_a, @c_r4, '35마1005', '투싼', 2022, 24000, TIMESTAMP(@today - INTERVAL 9 DAY, '09:00:00'), TIMESTAMP(@today - INTERVAL 9 DAY, '09:00:00'));
SET @v_v5 = LAST_INSERT_ID();
SET @d = @today - INTERVAL 8 DAY;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_v5, @a_engine_oil, '5eed0000-0000-4000-8000-000000000032', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a2, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_v5, @a_tire, '5eed0000-0000-4000-8000-000000000032', @d, NULL, 'INSPECT', 'GOOD', 'SHOP', @mech_a2, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
INSERT INTO customer (shop_id, name, phone, consent, status, anonymized_at, created_at, updated_at)
VALUES (@shop_a, '권태오', '010-0000-0015', TRUE, 'ACTIVE', NULL, TIMESTAMP(@today - INTERVAL 14 MONTH - INTERVAL 4 DAY, '09:00:00'), TIMESTAMP(@today - INTERVAL 14 MONTH - INTERVAL 4 DAY, '09:00:00'));
SET @c_r5 = LAST_INSERT_ID();
INSERT INTO vehicle (shop_id, customer_id, plate_number, model, model_year, latest_mileage, created_at, updated_at)
VALUES (@shop_a, @c_r5, '36바1006', '그랜저', 2017, 98000, TIMESTAMP(@today - INTERVAL 14 MONTH - INTERVAL 1 DAY, '09:00:00'), TIMESTAMP(@today - INTERVAL 14 MONTH - INTERVAL 1 DAY, '09:00:00'));
SET @v_v6 = LAST_INSERT_ID();
SET @d = @today - INTERVAL 14 MONTH;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_v6, @a_battery, '5eed0000-0000-4000-8000-000000000033', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_old, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_v6, @a_brake_pad, '5eed0000-0000-4000-8000-000000000033', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_old, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_v6, @a_engine_oil, '5eed0000-0000-4000-8000-000000000033', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_old, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
SET @d = @today - INTERVAL 7 MONTH - INTERVAL 20 DAY;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_v6, @a_brake_pad, '5eed0000-0000-4000-8000-000000000034', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_v6, @a_air_cleaner, '5eed0000-0000-4000-8000-000000000034', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_v6, @a_engine_oil, '5eed0000-0000-4000-8000-000000000034', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
SET @d = @today - INTERVAL 3 MONTH;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_v6, @a_engine_oil, '5eed0000-0000-4000-8000-000000000035', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a2, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_v6, @a_ac_filter, '5eed0000-0000-4000-8000-000000000035', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a2, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_v6, @a_tire, '5eed0000-0000-4000-8000-000000000035', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a2, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
SET @d = @today - INTERVAL 11 DAY;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_v6, @a_tire, '5eed0000-0000-4000-8000-000000000036', @d, NULL, 'INSPECT', 'GOOD', 'SHOP', @mech_a3, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
INSERT INTO vehicle (shop_id, customer_id, plate_number, model, model_year, latest_mileage, created_at, updated_at)
VALUES (@shop_a, @c_r5, '37사1007', '모닝', 2016, 87000, TIMESTAMP(@today - INTERVAL 8 MONTH - INTERVAL 1 DAY, '09:00:00'), TIMESTAMP(@today - INTERVAL 8 MONTH - INTERVAL 1 DAY, '09:00:00'));
SET @v_v7 = LAST_INSERT_ID();
SET @d = @today - INTERVAL 8 MONTH;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_v7, @a_engine_oil, '5eed0000-0000-4000-8000-000000000037', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_old, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_v7, @a_tire, '5eed0000-0000-4000-8000-000000000037', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_old, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
SET @d = @today - INTERVAL 1 MONTH - INTERVAL 20 DAY;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_v7, @a_engine_oil, '5eed0000-0000-4000-8000-000000000038', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a2, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_v7, @a_tire, '5eed0000-0000-4000-8000-000000000038', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a2, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_v7, @a_ac_filter, '5eed0000-0000-4000-8000-000000000038', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a2, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
SET @d = @today - INTERVAL 21 DAY;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_v7, @a_tire, '5eed0000-0000-4000-8000-000000000039', @d, NULL, 'INSPECT', 'GOOD', 'SHOP', @mech_old, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
INSERT INTO customer (shop_id, name, phone, consent, status, anonymized_at, created_at, updated_at)
VALUES (@shop_a, '류가온', '010-0000-0016', TRUE, 'ACTIVE', NULL, TIMESTAMP(@today - INTERVAL 12 MONTH - INTERVAL 4 DAY, '09:00:00'), TIMESTAMP(@today - INTERVAL 12 MONTH - INTERVAL 4 DAY, '09:00:00'));
SET @c_r6 = LAST_INSERT_ID();
INSERT INTO vehicle (shop_id, customer_id, plate_number, model, model_year, latest_mileage, created_at, updated_at)
VALUES (@shop_a, @c_r6, '38아1008', '쏘렌토', 2020, 61000, TIMESTAMP(@today - INTERVAL 12 MONTH - INTERVAL 1 DAY, '09:00:00'), TIMESTAMP(@today - INTERVAL 12 MONTH - INTERVAL 1 DAY, '09:00:00'));
SET @v_v8 = LAST_INSERT_ID();
SET @d = @today - INTERVAL 12 MONTH;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_v8, @a_battery, '5eed0000-0000-4000-8000-000000000040', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_v8, @a_engine_oil, '5eed0000-0000-4000-8000-000000000040', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
SET @d = @today - INTERVAL 5 MONTH;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_v8, @a_engine_oil, '5eed0000-0000-4000-8000-000000000041', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_old, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_v8, @a_ac_filter, '5eed0000-0000-4000-8000-000000000041', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_old, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_v8, @a_tire, '5eed0000-0000-4000-8000-000000000041', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_old, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_v8, @a_air_cleaner, '5eed0000-0000-4000-8000-000000000041', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_old, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_v8, @a_brake_pad, '5eed0000-0000-4000-8000-000000000041', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_old, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
SET @d = @today - INTERVAL 1 MONTH - INTERVAL 5 DAY;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_v8, @a_engine_oil, '5eed0000-0000-4000-8000-000000000042', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a3, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_v8, @a_tire, '5eed0000-0000-4000-8000-000000000042', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a3, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_v8, @a_ac_filter, '5eed0000-0000-4000-8000-000000000042', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a3, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
SET @d = @today - INTERVAL 6 DAY;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_v8, @a_battery, '5eed0000-0000-4000-8000-000000000043', @d, NULL, 'INSPECT', 'GOOD', 'SHOP', @mech_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
INSERT INTO customer (shop_id, name, phone, consent, status, anonymized_at, created_at, updated_at)
VALUES (@shop_a, '홍지안', '010-0000-0017', TRUE, 'ACTIVE', NULL, TIMESTAMP(@today - INTERVAL 20 DAY, '09:00:00'), TIMESTAMP(@today - INTERVAL 20 DAY, '09:00:00'));
SET @c_r7 = LAST_INSERT_ID();
INSERT INTO vehicle (shop_id, customer_id, plate_number, model, model_year, latest_mileage, created_at, updated_at)
VALUES (@shop_a, @c_r7, '39자1009', '스포티지', 2021, 33000, TIMESTAMP(@today - INTERVAL 20 DAY, '09:00:00'), TIMESTAMP(@today - INTERVAL 20 DAY, '09:00:00'));
SET @v_v9 = LAST_INSERT_ID();
INSERT INTO customer (shop_id, name, phone, consent, status, anonymized_at, created_at, updated_at)
VALUES (@shop_a, '노은찬', '010-0000-0018', TRUE, 'ACTIVE', NULL, TIMESTAMP(@today - INTERVAL 10 MONTH - INTERVAL 4 DAY, '09:00:00'), TIMESTAMP(@today - INTERVAL 10 MONTH - INTERVAL 4 DAY, '09:00:00'));
SET @c_r8 = LAST_INSERT_ID();
INSERT INTO vehicle (shop_id, customer_id, plate_number, model, model_year, latest_mileage, created_at, updated_at)
VALUES (@shop_a, @c_r8, '40차1010', '카니발', 2018, 105000, TIMESTAMP(@today - INTERVAL 10 MONTH - INTERVAL 1 DAY, '09:00:00'), TIMESTAMP(@today - INTERVAL 10 MONTH - INTERVAL 1 DAY, '09:00:00'));
SET @v_v10 = LAST_INSERT_ID();
SET @d = @today - INTERVAL 10 MONTH;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_v10, @a_tire, '5eed0000-0000-4000-8000-000000000044', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_v10, @a_engine_oil, '5eed0000-0000-4000-8000-000000000044', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
SET @d = @today - INTERVAL 4 MONTH;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_v10, @a_air_cleaner, '5eed0000-0000-4000-8000-000000000045', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a2, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_v10, @a_brake_pad, '5eed0000-0000-4000-8000-000000000045', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a2, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_v10, @a_ac_filter, '5eed0000-0000-4000-8000-000000000045', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a2, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
SET @d = @today - INTERVAL 1 MONTH - INTERVAL 20 DAY;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_v10, @a_engine_oil, '5eed0000-0000-4000-8000-000000000046', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a3, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_v10, @a_tire, '5eed0000-0000-4000-8000-000000000046', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a3, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
SET @d = @today - INTERVAL 19 DAY;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_v10, @a_air_cleaner, '5eed0000-0000-4000-8000-000000000047', @d, NULL, 'INSPECT', 'GOOD', 'SHOP', @mech_old, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
SET @d = @today - INTERVAL 3 DAY;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_v10, @a_battery, '5eed0000-0000-4000-8000-000000000048', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a2, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
INSERT INTO customer (shop_id, name, phone, consent, status, anonymized_at, created_at, updated_at)
VALUES (@shop_a, '임수아', '010-0000-0019', FALSE, 'ACTIVE', NULL, TIMESTAMP(@today - INTERVAL 11 MONTH - INTERVAL 14 DAY, '09:00:00'), TIMESTAMP(@today - INTERVAL 11 MONTH - INTERVAL 14 DAY, '09:00:00'));
SET @c_r9 = LAST_INSERT_ID();
INSERT INTO vehicle (shop_id, customer_id, plate_number, model, model_year, latest_mileage, created_at, updated_at)
VALUES (@shop_a, @c_r9, '41카1011', '셀토스', 2020, 47000, TIMESTAMP(@today - INTERVAL 11 MONTH - INTERVAL 11 DAY, '09:00:00'), TIMESTAMP(@today - INTERVAL 11 MONTH - INTERVAL 11 DAY, '09:00:00'));
SET @v_v11 = LAST_INSERT_ID();
SET @d = @today - INTERVAL 11 MONTH - INTERVAL 10 DAY;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_v11, @a_brake_pad, '5eed0000-0000-4000-8000-000000000049', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_old, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
SET @d = @today - INTERVAL 9 MONTH;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_v11, @a_engine_oil, '5eed0000-0000-4000-8000-000000000050', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_v11, @a_tire, '5eed0000-0000-4000-8000-000000000050', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
SET @d = @today - INTERVAL 16 DAY;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_v11, @a_tire, '5eed0000-0000-4000-8000-000000000051', @d, NULL, 'INSPECT', 'CAUTION', 'SHOP', @mech_old, '트레드 마모 진행, 교체 시기 확인 필요', TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
INSERT INTO customer (shop_id, name, phone, consent, status, anonymized_at, created_at, updated_at)
VALUES (@shop_a, '조현우', '010-0000-0020', FALSE, 'ACTIVE', NULL, TIMESTAMP(@today - INTERVAL 13 MONTH - INTERVAL 4 DAY, '09:00:00'), TIMESTAMP(@today - INTERVAL 13 MONTH - INTERVAL 4 DAY, '09:00:00'));
SET @c_r10 = LAST_INSERT_ID();
INSERT INTO vehicle (shop_id, customer_id, plate_number, model, model_year, latest_mileage, created_at, updated_at)
VALUES (@shop_a, @c_r10, '42타1012', '코나', 2019, 66000, TIMESTAMP(@today - INTERVAL 13 MONTH - INTERVAL 1 DAY, '09:00:00'), TIMESTAMP(@today - INTERVAL 13 MONTH - INTERVAL 1 DAY, '09:00:00'));
SET @v_v12 = LAST_INSERT_ID();
SET @d = @today - INTERVAL 13 MONTH;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_v12, @a_engine_oil, '5eed0000-0000-4000-8000-000000000052', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_v12, @a_air_cleaner, '5eed0000-0000-4000-8000-000000000052', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_v12, @a_ac_filter, '5eed0000-0000-4000-8000-000000000052', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
SET @d = @today - INTERVAL 4 MONTH - INTERVAL 5 DAY;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_v12, @a_tire, '5eed0000-0000-4000-8000-000000000053', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a2, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
SET @d = @today - INTERVAL 3 MONTH;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_v12, @a_ac_filter, '5eed0000-0000-4000-8000-000000000054', @d, NULL, 'EXTERNAL', NULL, 'CUSTOMER_STATEMENT', @mech_a2, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
SET @d = @today - INTERVAL 9 DAY;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_v12, @a_battery, '5eed0000-0000-4000-8000-000000000055', @d, NULL, 'INSPECT', 'GOOD', 'SHOP', @owner_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));

-- ---------------------------------------------------------------------
-- 이미 익명화된 고객 2명 (05 POL-43, 07 3.4·3.5): 이름 "(삭제된 고객)", 연락처 빈 값, 동의 해제, status ANONYMIZED + anonymized_at,
--   차량 번호는 익명-{차량 id}, 차종·연식·주행거리·정비 이력·예약은 남는다. 연락 기록의 memo는 없다.
--   목록(05)에는 나오지 않고 지난 예약·정비 이력에서 "(삭제된 고객)"으로만 보인다.
--   5년 지난 고객이라 정비소 개설일(D-38개월)보다 오래된 날짜를 쓴다(이전 시스템에서 옮겨 온 고객이라는 시연용 설정)
-- ---------------------------------------------------------------------
INSERT INTO customer (shop_id, name, phone, consent, status, anonymized_at, created_at, updated_at)
VALUES (@shop_a, '(삭제된 고객)', '', FALSE, 'ANONYMIZED', TIMESTAMP(@today - INTERVAL 17 DAY, '10:00:00'), TIMESTAMP(@today - INTERVAL 71 MONTH, '09:00:00'), TIMESTAMP(@today - INTERVAL 17 DAY, '10:00:00'));
SET @c_a1 = LAST_INSERT_ID();
SET @vid = (SELECT COALESCE(MAX(id), 0) + 1 FROM vehicle);
INSERT INTO vehicle (id, shop_id, customer_id, plate_number, model, model_year, latest_mileage, created_at, updated_at)
VALUES (@vid, @shop_a, @c_a1, CONCAT('익명-', @vid), '아반떼', 2014, 128000, TIMESTAMP(@today - INTERVAL 71 MONTH, '09:00:00'), TIMESTAMP(@today - INTERVAL 71 MONTH, '09:00:00'));
SET @v_va1 = @vid;
SET @d = @today - INTERVAL 68 MONTH;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_va1, @a_engine_oil, '5eed0000-0000-4000-8000-000000000056', @d, NULL, 'REPLACE', NULL, 'SHOP', @owner_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_va1, @a_brake_pad, '5eed0000-0000-4000-8000-000000000056', @d, NULL, 'REPLACE', NULL, 'SHOP', @owner_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
SET @d = @today - INTERVAL 65 MONTH;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_va1, @a_engine_oil, '5eed0000-0000-4000-8000-000000000057', @d, NULL, 'REPLACE', NULL, 'SHOP', @owner_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_va1, @a_tire, '5eed0000-0000-4000-8000-000000000057', @d, NULL, 'REPLACE', NULL, 'SHOP', @owner_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
INSERT INTO customer (shop_id, name, phone, consent, status, anonymized_at, created_at, updated_at)
VALUES (@shop_a, '(삭제된 고객)', '', FALSE, 'ANONYMIZED', TIMESTAMP(@today - INTERVAL 12 DAY, '10:00:00'), TIMESTAMP(@today - INTERVAL 69 MONTH, '09:00:00'), TIMESTAMP(@today - INTERVAL 12 DAY, '10:00:00'));
SET @c_a2 = LAST_INSERT_ID();
SET @vid = (SELECT COALESCE(MAX(id), 0) + 1 FROM vehicle);
INSERT INTO vehicle (id, shop_id, customer_id, plate_number, model, model_year, latest_mileage, created_at, updated_at)
VALUES (@vid, @shop_a, @c_a2, CONCAT('익명-', @vid), '쏘나타', 2013, 96000, TIMESTAMP(@today - INTERVAL 69 MONTH, '09:00:00'), TIMESTAMP(@today - INTERVAL 69 MONTH, '09:00:00'));
SET @v_va2 = @vid;
SET @d = @today - INTERVAL 66 MONTH;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_va2, @a_engine_oil, '5eed0000-0000-4000-8000-000000000058', @d, NULL, 'REPLACE', NULL, 'SHOP', @owner_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
SET @d = @today - INTERVAL 64 MONTH;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_va2, @a_engine_oil, '5eed0000-0000-4000-8000-000000000059', @d, NULL, 'REPLACE', NULL, 'SHOP', @owner_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_va2, @a_ac_filter, '5eed0000-0000-4000-8000-000000000059', @d, NULL, 'REPLACE', NULL, 'SHOP', @owner_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_va2, @a_tire, '5eed0000-0000-4000-8000-000000000059', @d, NULL, 'REPLACE', NULL, 'SHOP', @owner_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));

-- ---------------------------------------------------------------------
-- 보관 기간 경과 고객 (API 48 목록 3명, 49 익명화 시연) — 모두 동의 N이라 재점검 대상 목록에는 나오지 않는다
--   고예시: 방문 없이 등록한 지 5년 3개월 (기준일 = 등록일, lastVisitDate null) → 49 성공
--   남예시: 마지막 방문 5년 2개월 전 → 49 성공
--   도예시: 마지막 방문 5년 4개월 전이지만 앞으로 예약(D+3)이 있어 49가 409 HAS_ACTIVE_RESERVATION
-- 경계·비활성 (48 목록에 나오지 않는다)
--   엄직전: 마지막 방문 4년 10개월 전 → 49가 409 RETENTION_NOT_REACHED
--   구휴면: 비활성(INACTIVE) 고객, 이력 있음 — 검색에서 기본 제외, 재점검 대상·홈 숫자에서 빠진다
-- ---------------------------------------------------------------------
INSERT INTO customer (shop_id, name, phone, consent, status, anonymized_at, created_at, updated_at)
VALUES (@shop_a, '고예시', '010-0000-0021', FALSE, 'ACTIVE', NULL, TIMESTAMP(@today - INTERVAL 63 MONTH, '09:00:00'), TIMESTAMP(@today - INTERVAL 63 MONTH, '09:00:00'));
SET @c_k1 = LAST_INSERT_ID();
INSERT INTO vehicle (shop_id, customer_id, plate_number, model, model_year, latest_mileage, created_at, updated_at)
VALUES (@shop_a, @c_k1, '51거2001', '아반떼', 2012, NULL, TIMESTAMP(@today - INTERVAL 63 MONTH, '09:00:00'), TIMESTAMP(@today - INTERVAL 63 MONTH, '09:00:00'));
SET @v_vk1 = LAST_INSERT_ID();
INSERT INTO customer (shop_id, name, phone, consent, status, anonymized_at, created_at, updated_at)
VALUES (@shop_a, '남예시', '010-0000-0022', FALSE, 'ACTIVE', NULL, TIMESTAMP(@today - INTERVAL 72 MONTH, '09:00:00'), TIMESTAMP(@today - INTERVAL 72 MONTH, '09:00:00'));
SET @c_k2 = LAST_INSERT_ID();
INSERT INTO vehicle (shop_id, customer_id, plate_number, model, model_year, latest_mileage, created_at, updated_at)
VALUES (@shop_a, @c_k2, '52너2002', '쏘나타', 2011, 150000, TIMESTAMP(@today - INTERVAL 72 MONTH, '09:00:00'), TIMESTAMP(@today - INTERVAL 72 MONTH, '09:00:00'));
SET @v_vk2 = LAST_INSERT_ID();
SET @d = @today - INTERVAL 70 MONTH;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_vk2, @a_engine_oil, '5eed0000-0000-4000-8000-000000000060', @d, NULL, 'REPLACE', NULL, 'SHOP', @owner_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_vk2, @a_air_cleaner, '5eed0000-0000-4000-8000-000000000060', @d, NULL, 'REPLACE', NULL, 'SHOP', @owner_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
SET @d = @today - INTERVAL 62 MONTH;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_vk2, @a_engine_oil, '5eed0000-0000-4000-8000-000000000061', @d, NULL, 'REPLACE', NULL, 'SHOP', @owner_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_vk2, @a_tire, '5eed0000-0000-4000-8000-000000000061', @d, NULL, 'REPLACE', NULL, 'SHOP', @owner_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_vk2, @a_brake_pad, '5eed0000-0000-4000-8000-000000000061', @d, NULL, 'REPLACE', NULL, 'SHOP', @owner_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
INSERT INTO customer (shop_id, name, phone, consent, status, anonymized_at, created_at, updated_at)
VALUES (@shop_a, '도예시', '010-0000-0023', FALSE, 'ACTIVE', NULL, TIMESTAMP(@today - INTERVAL 70 MONTH, '09:00:00'), TIMESTAMP(@today - INTERVAL 70 MONTH, '09:00:00'));
SET @c_k3 = LAST_INSERT_ID();
INSERT INTO vehicle (shop_id, customer_id, plate_number, model, model_year, latest_mileage, created_at, updated_at)
VALUES (@shop_a, @c_k3, '53더2003', '그랜저', 2010, 170000, TIMESTAMP(@today - INTERVAL 70 MONTH, '09:00:00'), TIMESTAMP(@today - INTERVAL 70 MONTH, '09:00:00'));
SET @v_vk3 = LAST_INSERT_ID();
SET @d = @today - INTERVAL 64 MONTH;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_vk3, @a_engine_oil, '5eed0000-0000-4000-8000-000000000062', @d, NULL, 'REPLACE', NULL, 'SHOP', @owner_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_vk3, @a_ac_filter, '5eed0000-0000-4000-8000-000000000062', @d, NULL, 'REPLACE', NULL, 'SHOP', @owner_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
INSERT INTO customer (shop_id, name, phone, consent, status, anonymized_at, created_at, updated_at)
VALUES (@shop_a, '구휴면', '010-0000-0024', FALSE, 'INACTIVE', NULL, TIMESTAMP(@today - INTERVAL 20 MONTH, '09:00:00'), TIMESTAMP(@today - INTERVAL 3 MONTH, '10:00:00'));
SET @c_i1 = LAST_INSERT_ID();
INSERT INTO vehicle (shop_id, customer_id, plate_number, model, model_year, latest_mileage, created_at, updated_at)
VALUES (@shop_a, @c_i1, '54러2004', '모닝', 2014, 55000, TIMESTAMP(@today - INTERVAL 20 MONTH, '09:00:00'), TIMESTAMP(@today - INTERVAL 20 MONTH, '09:00:00'));
SET @v_vi1 = LAST_INSERT_ID();
SET @d = @today - INTERVAL 15 MONTH;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_vi1, @a_engine_oil, '5eed0000-0000-4000-8000-000000000063', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_vi1, @a_ac_filter, '5eed0000-0000-4000-8000-000000000063', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
SET @d = @today - INTERVAL 9 MONTH;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_vi1, @a_engine_oil, '5eed0000-0000-4000-8000-000000000064', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_vi1, @a_tire, '5eed0000-0000-4000-8000-000000000064', @d, NULL, 'REPLACE', NULL, 'SHOP', @mech_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
INSERT INTO customer (shop_id, name, phone, consent, status, anonymized_at, created_at, updated_at)
VALUES (@shop_a, '엄직전', '010-0000-0025', FALSE, 'ACTIVE', NULL, TIMESTAMP(@today - INTERVAL 65 MONTH, '09:00:00'), TIMESTAMP(@today - INTERVAL 65 MONTH, '09:00:00'));
SET @c_n1 = LAST_INSERT_ID();
INSERT INTO vehicle (shop_id, customer_id, plate_number, model, model_year, latest_mileage, created_at, updated_at)
VALUES (@shop_a, @c_n1, '55머2005', '레이', 2013, 88000, TIMESTAMP(@today - INTERVAL 65 MONTH, '09:00:00'), TIMESTAMP(@today - INTERVAL 65 MONTH, '09:00:00'));
SET @v_vn1 = LAST_INSERT_ID();
SET @d = @today - INTERVAL 62 MONTH;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_vn1, @a_engine_oil, '5eed0000-0000-4000-8000-000000000065', @d, NULL, 'REPLACE', NULL, 'SHOP', @owner_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));
SET @d = @today - INTERVAL 58 MONTH;
INSERT INTO maintenance_record (shop_id, vehicle_id, service_item_id, visit_key, record_date, mileage, record_type, inspect_result, source, staff_id, memo, created_at, updated_at)
VALUES (@shop_a, @v_vn1, @a_engine_oil, '5eed0000-0000-4000-8000-000000000066', @d, NULL, 'REPLACE', NULL, 'SHOP', @owner_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00')),
       (@shop_a, @v_vn1, @a_tire, '5eed0000-0000-4000-8000-000000000066', @d, NULL, 'REPLACE', NULL, 'SHOP', @owner_a, NULL, TIMESTAMP(@d, '11:00:00'), TIMESTAMP(@d, '11:00:00'));

-- ---------------------------------------------------------------------
-- 예약 (07 7.3 보강)
--   지난 4주: 완료는 같은 날 정비 기록이 있고(방문 완료), 취소·노쇼는 기록이 없다. 퇴사자(mech_old) 담당은 지난 예약뿐이다
--   앞으로 3주: RESERVED. 차량마다 유효 예약은 1건(POL-91). mech_a2가 앞으로 예약을 가장 많이 맡는다(비활성화 50이 409로 막히는 시연)
--   오늘 예약은 더하지 않는다(7.5 오늘 예약 3건 유지)
-- ---------------------------------------------------------------------
INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, purpose_other, purpose_memo, assignee_staff_id, created_by_staff_id, version, created_at, updated_at)
VALUES (@shop_a, @v_v1, TIMESTAMP(@today - INTERVAL 26 DAY, '10:00:00'), 'COMPLETED', FALSE, NULL, @mech_old, @mech_old, 2, TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 26 DAY, '10:00:00')) - INTERVAL 3 DAY, '09:00:00'), TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 26 DAY, '10:00:00')), '18:00:00'));
SET @r = LAST_INSERT_ID();
INSERT INTO reservation_item (shop_id, reservation_id, service_item_id, created_at) VALUES (@shop_a, @r, @a_battery, TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 26 DAY, '10:00:00')) - INTERVAL 3 DAY, '09:00:00'));
INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, purpose_other, purpose_memo, assignee_staff_id, created_by_staff_id, version, created_at, updated_at)
VALUES (@shop_a, @v_v1, TIMESTAMP(@today - INTERVAL 4 DAY, '16:00:00'), 'COMPLETED', FALSE, NULL, @mech_a3, @mech_a3, 2, TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 4 DAY, '16:00:00')) - INTERVAL 3 DAY, '09:00:00'), TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 4 DAY, '16:00:00')), '18:00:00'));
SET @r = LAST_INSERT_ID();
INSERT INTO reservation_item (shop_id, reservation_id, service_item_id, created_at) VALUES (@shop_a, @r, @a_ac_filter, TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 4 DAY, '16:00:00')) - INTERVAL 3 DAY, '09:00:00'));
INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, purpose_other, purpose_memo, assignee_staff_id, created_by_staff_id, version, created_at, updated_at)
VALUES (@shop_a, @v_v2, TIMESTAMP(@today - INTERVAL 19 DAY, '11:30:00'), 'COMPLETED', FALSE, NULL, @mech_a3, @mech_a3, 2, TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 19 DAY, '11:30:00')) - INTERVAL 3 DAY, '09:00:00'), TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 19 DAY, '11:30:00')), '18:00:00'));
SET @r = LAST_INSERT_ID();
INSERT INTO reservation_item (shop_id, reservation_id, service_item_id, created_at) VALUES (@shop_a, @r, @a_battery, TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 19 DAY, '11:30:00')) - INTERVAL 3 DAY, '09:00:00'));
INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, purpose_other, purpose_memo, assignee_staff_id, created_by_staff_id, version, created_at, updated_at)
VALUES (@shop_a, @v_v3, TIMESTAMP(@today - INTERVAL 24 DAY, '09:30:00'), 'COMPLETED', FALSE, NULL, @mech_old, @mech_old, 2, TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 24 DAY, '09:30:00')) - INTERVAL 3 DAY, '09:00:00'), TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 24 DAY, '09:30:00')), '18:00:00'));
SET @r = LAST_INSERT_ID();
INSERT INTO reservation_item (shop_id, reservation_id, service_item_id, created_at) VALUES (@shop_a, @r, @a_ac_filter, TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 24 DAY, '09:30:00')) - INTERVAL 3 DAY, '09:00:00'));
INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, purpose_other, purpose_memo, assignee_staff_id, created_by_staff_id, version, created_at, updated_at)
VALUES (@shop_a, @v_v4, TIMESTAMP(@today - INTERVAL 14 DAY, '14:00:00'), 'COMPLETED', FALSE, NULL, @mech_a, @mech_a, 2, TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 14 DAY, '14:00:00')) - INTERVAL 3 DAY, '09:00:00'), TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 14 DAY, '14:00:00')), '18:00:00'));
SET @r = LAST_INSERT_ID();
INSERT INTO reservation_item (shop_id, reservation_id, service_item_id, created_at) VALUES (@shop_a, @r, @a_battery, TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 14 DAY, '14:00:00')) - INTERVAL 3 DAY, '09:00:00'));
INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, purpose_other, purpose_memo, assignee_staff_id, created_by_staff_id, version, created_at, updated_at)
VALUES (@shop_a, @v_v5, TIMESTAMP(@today - INTERVAL 8 DAY, '09:30:00'), 'COMPLETED', FALSE, NULL, @mech_a2, @mech_a2, 2, TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 8 DAY, '09:30:00')) - INTERVAL 3 DAY, '09:00:00'), TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 8 DAY, '09:30:00')), '18:00:00'));
SET @r = LAST_INSERT_ID();
INSERT INTO reservation_item (shop_id, reservation_id, service_item_id, created_at) VALUES (@shop_a, @r, @a_engine_oil, TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 8 DAY, '09:30:00')) - INTERVAL 3 DAY, '09:00:00'));
INSERT INTO reservation_item (shop_id, reservation_id, service_item_id, created_at) VALUES (@shop_a, @r, @a_tire, TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 8 DAY, '09:30:00')) - INTERVAL 3 DAY, '09:00:00'));
INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, purpose_other, purpose_memo, assignee_staff_id, created_by_staff_id, version, created_at, updated_at)
VALUES (@shop_a, @v_v6, TIMESTAMP(@today - INTERVAL 11 DAY, '15:30:00'), 'COMPLETED', FALSE, NULL, @mech_a3, @mech_a3, 2, TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 11 DAY, '15:30:00')) - INTERVAL 3 DAY, '09:00:00'), TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 11 DAY, '15:30:00')), '18:00:00'));
SET @r = LAST_INSERT_ID();
INSERT INTO reservation_item (shop_id, reservation_id, service_item_id, created_at) VALUES (@shop_a, @r, @a_tire, TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 11 DAY, '15:30:00')) - INTERVAL 3 DAY, '09:00:00'));
INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, purpose_other, purpose_memo, assignee_staff_id, created_by_staff_id, version, created_at, updated_at)
VALUES (@shop_a, @v_v7, TIMESTAMP(@today - INTERVAL 21 DAY, '13:30:00'), 'COMPLETED', FALSE, NULL, @mech_old, @mech_old, 2, TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 21 DAY, '13:30:00')) - INTERVAL 3 DAY, '09:00:00'), TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 21 DAY, '13:30:00')), '18:00:00'));
SET @r = LAST_INSERT_ID();
INSERT INTO reservation_item (shop_id, reservation_id, service_item_id, created_at) VALUES (@shop_a, @r, @a_tire, TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 21 DAY, '13:30:00')) - INTERVAL 3 DAY, '09:00:00'));
INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, purpose_other, purpose_memo, assignee_staff_id, created_by_staff_id, version, created_at, updated_at)
VALUES (@shop_a, @v_v8, TIMESTAMP(@today - INTERVAL 6 DAY, '10:30:00'), 'COMPLETED', FALSE, NULL, @mech_a, @mech_a, 2, TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 6 DAY, '10:30:00')) - INTERVAL 3 DAY, '09:00:00'), TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 6 DAY, '10:30:00')), '18:00:00'));
SET @r = LAST_INSERT_ID();
INSERT INTO reservation_item (shop_id, reservation_id, service_item_id, created_at) VALUES (@shop_a, @r, @a_battery, TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 6 DAY, '10:30:00')) - INTERVAL 3 DAY, '09:00:00'));
INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, purpose_other, purpose_memo, assignee_staff_id, created_by_staff_id, version, created_at, updated_at)
VALUES (@shop_a, @v_v10, TIMESTAMP(@today - INTERVAL 19 DAY, '11:00:00'), 'COMPLETED', FALSE, NULL, @mech_old, @mech_old, 2, TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 19 DAY, '11:00:00')) - INTERVAL 3 DAY, '09:00:00'), TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 19 DAY, '11:00:00')), '18:00:00'));
SET @r = LAST_INSERT_ID();
INSERT INTO reservation_item (shop_id, reservation_id, service_item_id, created_at) VALUES (@shop_a, @r, @a_air_cleaner, TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 19 DAY, '11:00:00')) - INTERVAL 3 DAY, '09:00:00'));
INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, purpose_other, purpose_memo, assignee_staff_id, created_by_staff_id, version, created_at, updated_at)
VALUES (@shop_a, @v_v10, TIMESTAMP(@today - INTERVAL 3 DAY, '09:00:00'), 'COMPLETED', FALSE, NULL, @mech_a2, @mech_a2, 2, TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 3 DAY, '09:00:00')) - INTERVAL 3 DAY, '09:00:00'), TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 3 DAY, '09:00:00')), '18:00:00'));
SET @r = LAST_INSERT_ID();
INSERT INTO reservation_item (shop_id, reservation_id, service_item_id, created_at) VALUES (@shop_a, @r, @a_battery, TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 3 DAY, '09:00:00')) - INTERVAL 3 DAY, '09:00:00'));
INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, purpose_other, purpose_memo, assignee_staff_id, created_by_staff_id, version, created_at, updated_at)
VALUES (@shop_a, @v_v11, TIMESTAMP(@today - INTERVAL 16 DAY, '10:00:00'), 'COMPLETED', FALSE, NULL, @mech_old, @mech_old, 2, TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 16 DAY, '10:00:00')) - INTERVAL 3 DAY, '09:00:00'), TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 16 DAY, '10:00:00')), '18:00:00'));
SET @r = LAST_INSERT_ID();
INSERT INTO reservation_item (shop_id, reservation_id, service_item_id, created_at) VALUES (@shop_a, @r, @a_tire, TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 16 DAY, '10:00:00')) - INTERVAL 3 DAY, '09:00:00'));
INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, purpose_other, purpose_memo, assignee_staff_id, created_by_staff_id, version, created_at, updated_at)
VALUES (@shop_a, @v_v12, TIMESTAMP(@today - INTERVAL 9 DAY, '14:00:00'), 'COMPLETED', FALSE, NULL, @owner_a, @owner_a, 2, TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 9 DAY, '14:00:00')) - INTERVAL 3 DAY, '09:00:00'), TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 9 DAY, '14:00:00')), '18:00:00'));
SET @r = LAST_INSERT_ID();
INSERT INTO reservation_item (shop_id, reservation_id, service_item_id, created_at) VALUES (@shop_a, @r, @a_battery, TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 9 DAY, '14:00:00')) - INTERVAL 3 DAY, '09:00:00'));
INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, purpose_other, purpose_memo, assignee_staff_id, created_by_staff_id, version, created_at, updated_at)
VALUES (@shop_a, @v_v2, TIMESTAMP(@today - INTERVAL 12 DAY, '10:00:00'), 'CANCELED', FALSE, NULL, @mech_a, @mech_a, 1, TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 12 DAY, '10:00:00')) - INTERVAL 3 DAY, '09:00:00'), TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 12 DAY, '10:00:00')) - INTERVAL 1 DAY, '10:00:00'));
SET @r = LAST_INSERT_ID();
INSERT INTO reservation_item (shop_id, reservation_id, service_item_id, created_at) VALUES (@shop_a, @r, @a_engine_oil, TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 12 DAY, '10:00:00')) - INTERVAL 3 DAY, '09:00:00'));
INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, purpose_other, purpose_memo, assignee_staff_id, created_by_staff_id, version, created_at, updated_at)
VALUES (@shop_a, @v_v10, TIMESTAMP(@today - INTERVAL 8 DAY, '16:30:00'), 'CANCELED', FALSE, NULL, @mech_a2, @mech_a2, 1, TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 8 DAY, '16:30:00')) - INTERVAL 3 DAY, '09:00:00'), TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 8 DAY, '16:30:00')) - INTERVAL 1 DAY, '10:00:00'));
SET @r = LAST_INSERT_ID();
INSERT INTO reservation_item (shop_id, reservation_id, service_item_id, created_at) VALUES (@shop_a, @r, @a_brake_pad, TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 8 DAY, '16:30:00')) - INTERVAL 3 DAY, '09:00:00'));
INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, purpose_other, purpose_memo, assignee_staff_id, created_by_staff_id, version, created_at, updated_at)
VALUES (@shop_a, @v_v12, TIMESTAMP(@today - INTERVAL 17 DAY, '13:00:00'), 'NO_SHOW', FALSE, NULL, @mech_a3, @mech_a3, 1, TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 17 DAY, '13:00:00')) - INTERVAL 3 DAY, '09:00:00'), TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 17 DAY, '13:00:00')), '19:00:00'));
SET @r = LAST_INSERT_ID();
INSERT INTO reservation_item (shop_id, reservation_id, service_item_id, created_at) VALUES (@shop_a, @r, @a_tire, TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 17 DAY, '13:00:00')) - INTERVAL 3 DAY, '09:00:00'));
INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, purpose_other, purpose_memo, assignee_staff_id, created_by_staff_id, version, created_at, updated_at)
VALUES (@shop_a, @v_va1, TIMESTAMP(@today - INTERVAL 24 DAY, '11:00:00'), 'NO_SHOW', FALSE, NULL, @mech_old, @mech_old, 1, TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 24 DAY, '11:00:00')) - INTERVAL 3 DAY, '09:00:00'), TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 24 DAY, '11:00:00')), '19:00:00'));
SET @r = LAST_INSERT_ID();
INSERT INTO reservation_item (shop_id, reservation_id, service_item_id, created_at) VALUES (@shop_a, @r, @a_engine_oil, TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 24 DAY, '11:00:00')) - INTERVAL 3 DAY, '09:00:00'));
INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, purpose_other, purpose_memo, assignee_staff_id, created_by_staff_id, version, created_at, updated_at)
VALUES (@shop_a, @v_va2, TIMESTAMP(@today - INTERVAL 21 DAY, '15:00:00'), 'CANCELED', FALSE, NULL, @mech_a, @mech_a, 1, TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 21 DAY, '15:00:00')) - INTERVAL 3 DAY, '09:00:00'), TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 21 DAY, '15:00:00')) - INTERVAL 1 DAY, '10:00:00'));
SET @r = LAST_INSERT_ID();
INSERT INTO reservation_item (shop_id, reservation_id, service_item_id, created_at) VALUES (@shop_a, @r, @a_engine_oil, TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 21 DAY, '15:00:00')) - INTERVAL 3 DAY, '09:00:00'));
INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, purpose_other, purpose_memo, assignee_staff_id, created_by_staff_id, version, created_at, updated_at)
VALUES (@shop_a, @v_v3, TIMESTAMP(@today + INTERVAL 1 DAY, '09:30:00'), 'RESERVED', FALSE, NULL, @mech_a2, @mech_a2, 0, TIMESTAMP(@today - INTERVAL 1 DAY, '09:00:00'), TIMESTAMP(@today - INTERVAL 1 DAY, '09:00:00'));
SET @r = LAST_INSERT_ID();
INSERT INTO reservation_item (shop_id, reservation_id, service_item_id, created_at) VALUES (@shop_a, @r, @a_tire, TIMESTAMP(@today - INTERVAL 1 DAY, '09:00:00'));
INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, purpose_other, purpose_memo, assignee_staff_id, created_by_staff_id, version, created_at, updated_at)
VALUES (@shop_a, @v_v1, TIMESTAMP(@today + INTERVAL 1 DAY, '14:00:00'), 'RESERVED', FALSE, NULL, @mech_a3, @mech_a3, 0, TIMESTAMP(@today - INTERVAL 2 DAY, '09:00:00'), TIMESTAMP(@today - INTERVAL 2 DAY, '09:00:00'));
SET @r = LAST_INSERT_ID();
INSERT INTO reservation_item (shop_id, reservation_id, service_item_id, created_at) VALUES (@shop_a, @r, @a_tire, TIMESTAMP(@today - INTERVAL 2 DAY, '09:00:00'));
INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, purpose_other, purpose_memo, assignee_staff_id, created_by_staff_id, version, created_at, updated_at)
VALUES (@shop_a, @v_v4, TIMESTAMP(@today + INTERVAL 2 DAY, '13:00:00'), 'RESERVED', FALSE, NULL, @mech_a2, @mech_a2, 0, TIMESTAMP(@today - INTERVAL 1 DAY, '09:00:00'), TIMESTAMP(@today - INTERVAL 1 DAY, '09:00:00'));
SET @r = LAST_INSERT_ID();
INSERT INTO reservation_item (shop_id, reservation_id, service_item_id, created_at) VALUES (@shop_a, @r, @a_brake_pad, TIMESTAMP(@today - INTERVAL 1 DAY, '09:00:00'));
INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, purpose_other, purpose_memo, assignee_staff_id, created_by_staff_id, version, created_at, updated_at)
VALUES (@shop_a, @v_v9, TIMESTAMP(@today + INTERVAL 3 DAY, '11:00:00'), 'RESERVED', TRUE, '첫 방문 상담', @mech_a2, @mech_a2, 0, TIMESTAMP(@today - INTERVAL 1 DAY, '09:00:00'), TIMESTAMP(@today - INTERVAL 1 DAY, '09:00:00'));
INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, purpose_other, purpose_memo, assignee_staff_id, created_by_staff_id, version, created_at, updated_at)
VALUES (@shop_a, @v_v6, TIMESTAMP(@today + INTERVAL 4 DAY, '15:30:00'), 'RESERVED', FALSE, NULL, @mech_a, @mech_a, 0, TIMESTAMP(@today - INTERVAL 3 DAY, '09:00:00'), TIMESTAMP(@today - INTERVAL 3 DAY, '09:00:00'));
SET @r = LAST_INSERT_ID();
INSERT INTO reservation_item (shop_id, reservation_id, service_item_id, created_at) VALUES (@shop_a, @r, @a_engine_oil, TIMESTAMP(@today - INTERVAL 3 DAY, '09:00:00'));
INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, purpose_other, purpose_memo, assignee_staff_id, created_by_staff_id, version, created_at, updated_at)
VALUES (@shop_a, @v_v2, TIMESTAMP(@today + INTERVAL 6 DAY, '10:00:00'), 'RESERVED', FALSE, NULL, @mech_a3, @mech_a3, 0, TIMESTAMP(@today - INTERVAL 2 DAY, '09:00:00'), TIMESTAMP(@today - INTERVAL 2 DAY, '09:00:00'));
SET @r = LAST_INSERT_ID();
INSERT INTO reservation_item (shop_id, reservation_id, service_item_id, created_at) VALUES (@shop_a, @r, @a_air_cleaner, TIMESTAMP(@today - INTERVAL 2 DAY, '09:00:00'));
INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, purpose_other, purpose_memo, assignee_staff_id, created_by_staff_id, version, created_at, updated_at)
VALUES (@shop_a, @v_v10, TIMESTAMP(@today + INTERVAL 7 DAY, '16:00:00'), 'RESERVED', FALSE, NULL, @mech_a2, @mech_a2, 0, TIMESTAMP(@today - INTERVAL 1 DAY, '09:00:00'), TIMESTAMP(@today - INTERVAL 1 DAY, '09:00:00'));
SET @r = LAST_INSERT_ID();
INSERT INTO reservation_item (shop_id, reservation_id, service_item_id, created_at) VALUES (@shop_a, @r, @a_brake_pad, TIMESTAMP(@today - INTERVAL 1 DAY, '09:00:00'));
INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, purpose_other, purpose_memo, assignee_staff_id, created_by_staff_id, version, created_at, updated_at)
VALUES (@shop_a, @v_v12, TIMESTAMP(@today + INTERVAL 8 DAY, '09:30:00'), 'RESERVED', FALSE, NULL, @owner_a, @owner_a, 0, TIMESTAMP(@today - INTERVAL 4 DAY, '09:00:00'), TIMESTAMP(@today - INTERVAL 4 DAY, '09:00:00'));
SET @r = LAST_INSERT_ID();
INSERT INTO reservation_item (shop_id, reservation_id, service_item_id, created_at) VALUES (@shop_a, @r, @a_engine_oil, TIMESTAMP(@today - INTERVAL 4 DAY, '09:00:00'));
INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, purpose_other, purpose_memo, assignee_staff_id, created_by_staff_id, version, created_at, updated_at)
VALUES (@shop_a, @v_v7, TIMESTAMP(@today + INTERVAL 10 DAY, '13:30:00'), 'RESERVED', FALSE, NULL, @mech_a2, @mech_a2, 0, TIMESTAMP(@today - INTERVAL 2 DAY, '09:00:00'), TIMESTAMP(@today - INTERVAL 2 DAY, '09:00:00'));
SET @r = LAST_INSERT_ID();
INSERT INTO reservation_item (shop_id, reservation_id, service_item_id, created_at) VALUES (@shop_a, @r, @a_tire, TIMESTAMP(@today - INTERVAL 2 DAY, '09:00:00'));
INSERT INTO reservation_item (shop_id, reservation_id, service_item_id, created_at) VALUES (@shop_a, @r, @a_ac_filter, TIMESTAMP(@today - INTERVAL 2 DAY, '09:00:00'));
INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, purpose_other, purpose_memo, assignee_staff_id, created_by_staff_id, version, created_at, updated_at)
VALUES (@shop_a, @v_vk3, TIMESTAMP(@today + INTERVAL 3 DAY, '15:00:00'), 'RESERVED', FALSE, NULL, @mech_a2, @mech_a2, 0, TIMESTAMP(@today - INTERVAL 2 DAY, '09:00:00'), TIMESTAMP(@today - INTERVAL 2 DAY, '09:00:00'));
SET @r = LAST_INSERT_ID();
INSERT INTO reservation_item (shop_id, reservation_id, service_item_id, created_at) VALUES (@shop_a, @r, @a_engine_oil, TIMESTAMP(@today - INTERVAL 2 DAY, '09:00:00'));
INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, purpose_other, purpose_memo, assignee_staff_id, created_by_staff_id, version, created_at, updated_at)
VALUES (@shop_a, @v_v5, TIMESTAMP(@today + INTERVAL 13 DAY, '10:30:00'), 'RESERVED', FALSE, NULL, @mech_a3, @mech_a3, 0, TIMESTAMP(@today - INTERVAL 1 DAY, '09:00:00'), TIMESTAMP(@today - INTERVAL 1 DAY, '09:00:00'));
SET @r = LAST_INSERT_ID();
INSERT INTO reservation_item (shop_id, reservation_id, service_item_id, created_at) VALUES (@shop_a, @r, @a_engine_oil, TIMESTAMP(@today - INTERVAL 1 DAY, '09:00:00'));
INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, purpose_other, purpose_memo, assignee_staff_id, created_by_staff_id, version, created_at, updated_at)
VALUES (@shop_a, @v_v11, TIMESTAMP(@today + INTERVAL 15 DAY, '14:30:00'), 'RESERVED', FALSE, NULL, @mech_a2, @mech_a2, 0, TIMESTAMP(@today - INTERVAL 3 DAY, '09:00:00'), TIMESTAMP(@today - INTERVAL 3 DAY, '09:00:00'));
SET @r = LAST_INSERT_ID();
INSERT INTO reservation_item (shop_id, reservation_id, service_item_id, created_at) VALUES (@shop_a, @r, @a_brake_pad, TIMESTAMP(@today - INTERVAL 3 DAY, '09:00:00'));
INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, purpose_other, purpose_memo, assignee_staff_id, created_by_staff_id, version, created_at, updated_at)
VALUES (@shop_a, @v_v8, TIMESTAMP(@today + INTERVAL 19 DAY, '10:00:00'), 'RESERVED', FALSE, NULL, @mech_a3, @mech_a3, 0, TIMESTAMP(@today - INTERVAL 1 DAY, '09:00:00'), TIMESTAMP(@today - INTERVAL 1 DAY, '09:00:00'));
SET @r = LAST_INSERT_ID();
INSERT INTO reservation_item (shop_id, reservation_id, service_item_id, created_at) VALUES (@shop_a, @r, @a_tire, TIMESTAMP(@today - INTERVAL 1 DAY, '09:00:00'));

-- 「노쇼 후 미예약」 차량 1대 (chagok-backend#259, eunjung01230 요청, 57 NO_SHOW_NOT_FOLLOWED): 66카0011(오세훈, 동의 Y, 활성)이
--   D-6 노쇼였고 그 뒤 등록된 예약(취소·노쇼 제외)·방문이 없으며, 오세훈의 연락 기록은 D-45뿐이라 노쇼 시각 뒤 연락도 없다.
--   이 차량은 정비 기록이 없어(전부 미확인) 재점검 대상이 아니고, 오세훈은 이미 연락할 고객이라 7.5 숫자(오늘 예약 3·연락할 고객 5·대상 6대)는 그대로다.
--   A의 기존 노쇼 2건(12가0012 D-17, 익명화 고객 차량 D-24)은 뒤에 예약·방문이 있거나 익명화라 이 목록에 나오지 않는다
INSERT INTO reservation (shop_id, vehicle_id, reserved_at, status, purpose_other, purpose_memo, assignee_staff_id, created_by_staff_id, version, created_at, updated_at)
VALUES (@shop_a, @v_66ka, TIMESTAMP(@today - INTERVAL 6 DAY, '14:30:00'), 'NO_SHOW', FALSE, NULL, @mech_a2, @mech_a2, 1, TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 6 DAY, '14:30:00')) - INTERVAL 3 DAY, '09:00:00'), TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 6 DAY, '14:30:00')), '19:00:00'));
SET @r = LAST_INSERT_ID();
INSERT INTO reservation_item (shop_id, reservation_id, service_item_id, created_at) VALUES (@shop_a, @r, @a_engine_oil, TIMESTAMP(DATE(TIMESTAMP(@today - INTERVAL 6 DAY, '14:30:00')) - INTERVAL 3 DAY, '09:00:00'));

-- ---------------------------------------------------------------------
-- 연락 기록 +4행 (07 7.6 보강): 익명화 고객 2행(memo 없음), 일반 고객 2행. 대상 판정에는 쓰지 않는다.
-- ---------------------------------------------------------------------
INSERT INTO contact_log (shop_id, customer_id, result, memo, contacted_at, staff_id, created_at)
VALUES (@shop_a, @c_a1, 'CONTACTED', NULL, TIMESTAMP(@today - INTERVAL 66 MONTH, '11:00:00'), @owner_a, TIMESTAMP(@today - INTERVAL 66 MONTH, '11:00:00'));
INSERT INTO contact_log (shop_id, customer_id, result, memo, contacted_at, staff_id, created_at)
VALUES (@shop_a, @c_a2, 'ABSENT', NULL, TIMESTAMP(@today - INTERVAL 65 MONTH, '11:00:00'), @owner_a, TIMESTAMP(@today - INTERVAL 65 MONTH, '11:00:00'));
INSERT INTO contact_log (shop_id, customer_id, result, memo, contacted_at, staff_id, created_at)
VALUES (@shop_a, @c_r1, 'CONTACTED', NULL, TIMESTAMP(@today - INTERVAL 12 DAY, '11:00:00'), @mech_a2, TIMESTAMP(@today - INTERVAL 12 DAY, '11:00:00'));
INSERT INTO contact_log (shop_id, customer_id, result, memo, contacted_at, staff_id, created_at)
VALUES (@shop_a, @c_r2, 'RESERVED', NULL, TIMESTAMP(@today - INTERVAL 20 DAY, '11:00:00'), @mech_a, TIMESTAMP(@today - INTERVAL 20 DAY, '11:00:00'));

-- =====================================================================
-- 시연 시드 확장 (chagok-backend#259, L3): A·B 약관 동의 · 정비소 C(최초 로그인 시험용) · A 정비소 재고
--   위의 기존 행·id는 바꾸지 않고 아래 행만 파일 끝에 더한다. 7.5 기대값(오늘 예약 3건·오늘 연락할 고객 5명·재점검 대상 6대·
--   A 고객 27명·차량 30대)은 그대로다(예약·고객·차량·정비 기록을 더하지 않는다).
--   id: shop 3 C / staff 7 owner_c / service_item C 13~18
--   정비소 D(5년 운영 통계용)는 데이터가 커서 GitHub에 올리지 않고 db/seed/local/ 에서 로컬로만 쓴다(.gitignore).
-- =====================================================================

-- ---------------------------------------------------------------------
-- A·B 약관 동의 (05 POL-145, 07 4.4): 두 정비소 사장은 약관 동의 단계(52)를 건너뛴다. 정비소 개설(D-38개월) 한 달 뒤 10:00
--   terms_version 은 서버 설정 chagok.terms.version 의 기본값과 같다. 설정을 바꾸면 이 값도 같이 바꾼다
--   (DemoSeedTest 가 TestTermsAgreement.CURRENT_VERSION 과 같은지 본다)
-- ---------------------------------------------------------------------
INSERT INTO terms_agreement (shop_id, staff_id, terms_version, accepted_at, created_at)
VALUES (@shop_a, @owner_a, '2026-11-23', TIMESTAMP(@today - INTERVAL 37 MONTH, '10:00:00'), TIMESTAMP(@today - INTERVAL 37 MONTH, '10:00:00'));
INSERT INTO terms_agreement (shop_id, staff_id, terms_version, accepted_at, created_at)
VALUES (@shop_b, @owner_b, '2026-11-23', TIMESTAMP(@today - INTERVAL 37 MONTH, '10:00:00'), TIMESTAMP(@today - INTERVAL 37 MONTH, '10:00:00'));

-- ---------------------------------------------------------------------
-- 정비소 C — 최초 로그인 시험용 (05 POL-143·144, 08 03 → 24 → 52 → 67)
--   사장 owner_c: password_change_required = TRUE, 약관 동의 행 없음, 고객·차량·예약 없음.
--   임시 비밀번호는 POL-141 규칙에 맞는 강한 값이고 시드에는 BCrypt 해시만 둔다(원문은 시드·문서·PR에 쓰지 않는다. 시연 계정 1234 와 다르다).
--   사업장 필수정보(E1): 정비소 이름·사업자등록번호·주소만 있고, 대표자 성명·전화번호·운영시간(shop_business_hours 행 없음)은 비어 있다
--   → profile_completed_at 이 없어 67 missingFields = ownerName·ownerPhone·businessHours. 이름·번호·주소는 담당자가 정한 실제 기관 값이다.
--   기준표 6행은 정비소마다 넣는다(07 6.1).
-- ---------------------------------------------------------------------
INSERT INTO shop (name, phone, brn, shop_address, status, created_by_admin_id, created_at,
                  owner_name, owner_phone, hours_effective_from, profile_completed_at)
VALUES ('을지대학교 산학협력단', '02-0000-0003', '3058213347', '경기도 성남시 수정구 산성대로 553', 'ACTIVE', NULL, @created_shop,
        NULL, NULL, NULL, NULL);
SET @shop_c = LAST_INSERT_ID();
INSERT INTO staff (shop_id, login_id, password_hash, name, role, password_change_required, created_at)
VALUES (@shop_c, 'owner_c', '$2a$10$7QmmaaHyp208.SskaHSnCOLdFsxo53hQqLTHUsZk32nr/0uzYedTm', '신사장', 'OWNER', TRUE, @created_shop);
SET @owner_c = LAST_INSERT_ID();
INSERT INTO service_item (shop_id, code, name, cycle_months, cycle_km, active, sort_order, created_at)
VALUES (@shop_c, 'ENGINE_OIL', '엔진오일', 6, 10000, TRUE, 1, @created_shop);
INSERT INTO service_item (shop_id, code, name, cycle_months, cycle_km, active, sort_order, created_at)
VALUES (@shop_c, 'AIR_CLEANER', '에어클리너', 12, 15000, TRUE, 2, @created_shop);
INSERT INTO service_item (shop_id, code, name, cycle_months, cycle_km, active, sort_order, created_at)
VALUES (@shop_c, 'AC_FILTER', '에어컨필터', 6, 10000, TRUE, 3, @created_shop);
INSERT INTO service_item (shop_id, code, name, cycle_months, cycle_km, active, sort_order, created_at)
VALUES (@shop_c, 'BRAKE_PAD', '브레이크패드', 12, 20000, TRUE, 4, @created_shop);
INSERT INTO service_item (shop_id, code, name, cycle_months, cycle_km, active, sort_order, created_at)
VALUES (@shop_c, 'TIRE', '타이어 상태 점검', 6, 10000, TRUE, 5, @created_shop);
INSERT INTO service_item (shop_id, code, name, cycle_months, cycle_km, active, sort_order, created_at)
VALUES (@shop_c, 'BATTERY', '배터리', 36, 60000, TRUE, 6, @created_shop);

-- ---------------------------------------------------------------------
-- A 정비소 재고 (P2-E4, V8 part·stock_movement·maintenance_part_usage — chagok-backend#259, 이슈 댓글 eunjung01230 요구)
--   부품 8개: 정상 5(P1·P3·P5·P7·P8) · 부족 2(P2·P4, 0 < 현재고 ≤ 안전재고) · 품절 1(P6, 현재고 0). 단위 EA·L 모두. part_no 는 정비소 안에서 중복 없음
--   stock_movement: 부품마다 INITIAL 1행(D-8개월 09:00, owner_a). 정비 사용(STOCK)이 있는 부품은 MAINTENANCE_OUT 도 넣는다
--     (delta 음수, vehicle_id·visit_key = 그 방문, 시각 = 그 방문 기록 시각 11:00, 정비사 mech_a). after = before + delta, 마지막 after = part.current_quantity
--   maintenance_part_usage: 기존 A 방문 3개(위 정비 기록의 visit_key)
--     ...0001 12가0001 엔진오일 교체(D-6M-7d): P1 4L STOCK · P3 1EA STOCK · P2 4L CUSTOMER(고객 지참, 재고 불변)
--     ...0014 55차0010 에어클리너·에어컨필터 교체(D-3M): P4 1EA STOCK · P5 1EA STOCK
--     ...0015 55차0010 엔진오일 교체(D-1M): P1 4L STOCK · P3 1EA STOCK · P8 1EA EXTERNAL(외부 구매, 재고 불변)
--   STOCK 수량 = MAINTENANCE_OUT 수량. EXTERNAL·CUSTOMER 는 재고를 움직이지 않는다
--   현재고: P1 60-4-4=52 · P2 8.5 · P3 30-1-1=28 · P4 6-1=5(안전 5, 부족) · P5 12-1=11 · P6 0(입고 전, 안전 4) · P7 25.5 · P8 6
-- ---------------------------------------------------------------------
SET @stock_init = TIMESTAMP(@today - INTERVAL 8 MONTH, '09:00:00');
SET @t_v1 = TIMESTAMP(@today - INTERVAL 6 MONTH - INTERVAL 7 DAY, '11:00:00');
SET @t_v14 = TIMESTAMP(@today - INTERVAL 3 MONTH, '11:00:00');
SET @t_v15 = TIMESTAMP(@today - INTERVAL 1 MONTH, '11:00:00');
SET @k_v1 = '5eed0000-0000-4000-8000-000000000001';
SET @k_v14 = '5eed0000-0000-4000-8000-000000000014';
SET @k_v15 = '5eed0000-0000-4000-8000-000000000015';

-- P1 엔진오일 5W-30 (L, 정상 52 / 안전 20): INITIAL 60 → 0001 -4 → 0015 -4
INSERT INTO part (shop_id, part_no, name, category, manufacturer, spec, unit, current_quantity, safety_quantity, location, supplier_name,
                  last_in_at, last_used_at, active, version, created_at, updated_at)
VALUES (@shop_a, 'OIL-5W30', '엔진오일 5W-30', 'OIL', '시연오일', '합성유 5W-30', 'L', 52.00, 20.00, 'A-01', '시연부품상사',
        @stock_init, @t_v15, TRUE, 0, @stock_init, @t_v15);
SET @p_oil5 = LAST_INSERT_ID();
-- P2 엔진오일 0W-20 (L, 부족 8.5 / 안전 10): INITIAL 8.5, 사용 없음 (고객 지참 사용만 있다)
INSERT INTO part (shop_id, part_no, name, category, manufacturer, spec, unit, current_quantity, safety_quantity, location, supplier_name,
                  last_in_at, last_used_at, active, version, created_at, updated_at)
VALUES (@shop_a, 'OIL-0W20', '엔진오일 0W-20', 'OIL', '시연오일', '합성유 0W-20', 'L', 8.50, 10.00, 'A-02', '시연부품상사',
        @stock_init, NULL, TRUE, 0, @stock_init, @stock_init);
SET @p_oil0 = LAST_INSERT_ID();
-- P3 오일필터 (EA, 정상 28 / 안전 10): INITIAL 30 → 0001 -1 → 0015 -1
INSERT INTO part (shop_id, part_no, name, category, manufacturer, spec, unit, current_quantity, safety_quantity, location, supplier_name,
                  last_in_at, last_used_at, active, version, created_at, updated_at)
VALUES (@shop_a, 'FLT-OIL-01', '오일필터', 'FILTER', '시연필터', '승용 공용', 'EA', 28.00, 10.00, 'B-01', '시연부품상사',
        @stock_init, @t_v15, TRUE, 0, @stock_init, @t_v15);
SET @p_oilflt = LAST_INSERT_ID();
-- P4 에어클리너 필터 (EA, 부족 5 / 안전 5): INITIAL 6 → 0014 -1
INSERT INTO part (shop_id, part_no, name, category, manufacturer, spec, unit, current_quantity, safety_quantity, location, supplier_name,
                  last_in_at, last_used_at, active, version, created_at, updated_at)
VALUES (@shop_a, 'FLT-AIR-01', '에어클리너 필터', 'FILTER', '시연필터', '승용 공용', 'EA', 5.00, 5.00, 'B-02', '시연부품상사',
        @stock_init, @t_v14, TRUE, 0, @stock_init, @t_v14);
SET @p_airflt = LAST_INSERT_ID();
-- P5 에어컨필터 (EA, 정상 11 / 안전 4): INITIAL 12 → 0014 -1
INSERT INTO part (shop_id, part_no, name, category, manufacturer, spec, unit, current_quantity, safety_quantity, location, supplier_name,
                  last_in_at, last_used_at, active, version, created_at, updated_at)
VALUES (@shop_a, 'FLT-CAB-01', '에어컨필터', 'FILTER', '시연필터', '활성탄 승용', 'EA', 11.00, 4.00, 'B-03', '시연부품상사',
        @stock_init, @t_v14, TRUE, 0, @stock_init, @t_v14);
SET @p_cabflt = LAST_INSERT_ID();
-- P6 브레이크패드(앞) (EA, 품절 0 / 안전 4): 등록만 하고 아직 입고 전 → INITIAL 수량 0
INSERT INTO part (shop_id, part_no, name, category, manufacturer, spec, unit, current_quantity, safety_quantity, location, supplier_name,
                  last_in_at, last_used_at, active, version, created_at, updated_at)
VALUES (@shop_a, 'BRK-PAD-F', '브레이크패드(앞)', 'BRAKE', '시연브레이크', '승용 앞축 세트', 'EA', 0.00, 4.00, 'C-01', '시연부품상사',
        NULL, NULL, TRUE, 0, @stock_init, @stock_init);
SET @p_brake = LAST_INSERT_ID();
-- P7 냉각수 (L, 정상 25.5 / 안전 10): INITIAL 25.5 (소수 단위 확인용)
INSERT INTO part (shop_id, part_no, name, category, manufacturer, spec, unit, current_quantity, safety_quantity, location, supplier_name,
                  last_in_at, last_used_at, active, version, created_at, updated_at)
VALUES (@shop_a, 'CNS-COOL-50', '냉각수 50:50', 'CONSUMABLE', '시연케미칼', '부동액 혼합 50:50', 'L', 25.50, 10.00, 'C-02', '시연부품상사',
        @stock_init, NULL, TRUE, 0, @stock_init, @stock_init);
SET @p_coolant = LAST_INSERT_ID();
-- P8 와이퍼 블레이드 600mm (EA, 정상 6 / 안전 2): INITIAL 6 (외부 구매 사용 줄만 있다)
INSERT INTO part (shop_id, part_no, name, category, manufacturer, spec, unit, current_quantity, safety_quantity, location, supplier_name,
                  last_in_at, last_used_at, active, version, created_at, updated_at)
VALUES (@shop_a, 'CNS-WPR-600', '와이퍼 블레이드 600mm', 'CONSUMABLE', '시연와이퍼', '600mm', 'EA', 6.00, 2.00, 'C-03', '시연부품상사',
        @stock_init, NULL, TRUE, 0, @stock_init, @stock_init);
SET @p_wiper = LAST_INSERT_ID();

-- INITIAL (부품마다 1행)
INSERT INTO stock_movement (shop_id, part_id, type, delta, before_quantity, after_quantity, staff_id, vehicle_id, visit_key, memo, created_at)
VALUES (@shop_a, @p_oil5, 'INITIAL', 60.00, 0.00, 60.00, @owner_a, NULL, NULL, '초기 재고', @stock_init);
INSERT INTO stock_movement (shop_id, part_id, type, delta, before_quantity, after_quantity, staff_id, vehicle_id, visit_key, memo, created_at)
VALUES (@shop_a, @p_oil0, 'INITIAL', 8.50, 0.00, 8.50, @owner_a, NULL, NULL, '초기 재고', @stock_init);
INSERT INTO stock_movement (shop_id, part_id, type, delta, before_quantity, after_quantity, staff_id, vehicle_id, visit_key, memo, created_at)
VALUES (@shop_a, @p_oilflt, 'INITIAL', 30.00, 0.00, 30.00, @owner_a, NULL, NULL, '초기 재고', @stock_init);
INSERT INTO stock_movement (shop_id, part_id, type, delta, before_quantity, after_quantity, staff_id, vehicle_id, visit_key, memo, created_at)
VALUES (@shop_a, @p_airflt, 'INITIAL', 6.00, 0.00, 6.00, @owner_a, NULL, NULL, '초기 재고', @stock_init);
INSERT INTO stock_movement (shop_id, part_id, type, delta, before_quantity, after_quantity, staff_id, vehicle_id, visit_key, memo, created_at)
VALUES (@shop_a, @p_cabflt, 'INITIAL', 12.00, 0.00, 12.00, @owner_a, NULL, NULL, '초기 재고', @stock_init);
INSERT INTO stock_movement (shop_id, part_id, type, delta, before_quantity, after_quantity, staff_id, vehicle_id, visit_key, memo, created_at)
VALUES (@shop_a, @p_brake, 'INITIAL', 0.00, 0.00, 0.00, @owner_a, NULL, NULL, '등록만 하고 입고 전', @stock_init);
INSERT INTO stock_movement (shop_id, part_id, type, delta, before_quantity, after_quantity, staff_id, vehicle_id, visit_key, memo, created_at)
VALUES (@shop_a, @p_coolant, 'INITIAL', 25.50, 0.00, 25.50, @owner_a, NULL, NULL, '초기 재고', @stock_init);
INSERT INTO stock_movement (shop_id, part_id, type, delta, before_quantity, after_quantity, staff_id, vehicle_id, visit_key, memo, created_at)
VALUES (@shop_a, @p_wiper, 'INITIAL', 6.00, 0.00, 6.00, @owner_a, NULL, NULL, '초기 재고', @stock_init);

-- MAINTENANCE_OUT (STOCK 사용과 같은 수량)
INSERT INTO stock_movement (shop_id, part_id, type, delta, before_quantity, after_quantity, staff_id, vehicle_id, visit_key, memo, created_at)
VALUES (@shop_a, @p_oil5, 'MAINTENANCE_OUT', -4.00, 60.00, 56.00, @mech_a, @v_12ga, @k_v1, NULL, @t_v1);
INSERT INTO stock_movement (shop_id, part_id, type, delta, before_quantity, after_quantity, staff_id, vehicle_id, visit_key, memo, created_at)
VALUES (@shop_a, @p_oilflt, 'MAINTENANCE_OUT', -1.00, 30.00, 29.00, @mech_a, @v_12ga, @k_v1, NULL, @t_v1);
INSERT INTO stock_movement (shop_id, part_id, type, delta, before_quantity, after_quantity, staff_id, vehicle_id, visit_key, memo, created_at)
VALUES (@shop_a, @p_airflt, 'MAINTENANCE_OUT', -1.00, 6.00, 5.00, @mech_a, @v_55cha, @k_v14, NULL, @t_v14);
INSERT INTO stock_movement (shop_id, part_id, type, delta, before_quantity, after_quantity, staff_id, vehicle_id, visit_key, memo, created_at)
VALUES (@shop_a, @p_cabflt, 'MAINTENANCE_OUT', -1.00, 12.00, 11.00, @mech_a, @v_55cha, @k_v14, NULL, @t_v14);
INSERT INTO stock_movement (shop_id, part_id, type, delta, before_quantity, after_quantity, staff_id, vehicle_id, visit_key, memo, created_at)
VALUES (@shop_a, @p_oil5, 'MAINTENANCE_OUT', -4.00, 56.00, 52.00, @mech_a, @v_55cha, @k_v15, NULL, @t_v15);
INSERT INTO stock_movement (shop_id, part_id, type, delta, before_quantity, after_quantity, staff_id, vehicle_id, visit_key, memo, created_at)
VALUES (@shop_a, @p_oilflt, 'MAINTENANCE_OUT', -1.00, 29.00, 28.00, @mech_a, @v_55cha, @k_v15, NULL, @t_v15);

-- 방문별 사용 부품 (STOCK 6 · EXTERNAL 1 · CUSTOMER 1)
INSERT INTO maintenance_part_usage (shop_id, vehicle_id, visit_key, part_id, quantity, source, created_at, updated_at)
VALUES (@shop_a, @v_12ga, @k_v1, @p_oil5, 4.00, 'STOCK', @t_v1, @t_v1);
INSERT INTO maintenance_part_usage (shop_id, vehicle_id, visit_key, part_id, quantity, source, created_at, updated_at)
VALUES (@shop_a, @v_12ga, @k_v1, @p_oilflt, 1.00, 'STOCK', @t_v1, @t_v1);
INSERT INTO maintenance_part_usage (shop_id, vehicle_id, visit_key, part_id, quantity, source, created_at, updated_at)
VALUES (@shop_a, @v_12ga, @k_v1, @p_oil0, 4.00, 'CUSTOMER', @t_v1, @t_v1);
INSERT INTO maintenance_part_usage (shop_id, vehicle_id, visit_key, part_id, quantity, source, created_at, updated_at)
VALUES (@shop_a, @v_55cha, @k_v14, @p_airflt, 1.00, 'STOCK', @t_v14, @t_v14);
INSERT INTO maintenance_part_usage (shop_id, vehicle_id, visit_key, part_id, quantity, source, created_at, updated_at)
VALUES (@shop_a, @v_55cha, @k_v14, @p_cabflt, 1.00, 'STOCK', @t_v14, @t_v14);
INSERT INTO maintenance_part_usage (shop_id, vehicle_id, visit_key, part_id, quantity, source, created_at, updated_at)
VALUES (@shop_a, @v_55cha, @k_v15, @p_oil5, 4.00, 'STOCK', @t_v15, @t_v15);
INSERT INTO maintenance_part_usage (shop_id, vehicle_id, visit_key, part_id, quantity, source, created_at, updated_at)
VALUES (@shop_a, @v_55cha, @k_v15, @p_oilflt, 1.00, 'STOCK', @t_v15, @t_v15);
INSERT INTO maintenance_part_usage (shop_id, vehicle_id, visit_key, part_id, quantity, source, created_at, updated_at)
VALUES (@shop_a, @v_55cha, @k_v15, @p_wiper, 1.00, 'EXTERNAL', @t_v15, @t_v15);
