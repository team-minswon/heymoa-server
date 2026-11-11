-- 빌링키 삭제 재시도 한도(PRO-75, APP-1559). 한도까지 보내고도 결과를 모르면 이 열을 세우고 삭제 worker 후보에서 뺀다.
-- 새 열(기본 false)만 더하므로 기존 값을 덮지 않는다. 되돌리려면 열을 지우면 된다(멈춘 수단은 다시 후보가 된다).
ALTER TABLE billing_payment_methods ADD COLUMN key_deletion_manual_review BOOLEAN NOT NULL DEFAULT false;
