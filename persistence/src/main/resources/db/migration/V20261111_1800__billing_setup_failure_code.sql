-- 카드 등록 실패 callback·발급 거절의 정제된 코드(PRO-75, APP-1556). PG 원문 메시지는 두지 않는다. 새 열이라 기존 행은 NULL 이다.
ALTER TABLE billing_setups ADD COLUMN failure_code VARCHAR(64);
