-- 빌링키 삭제 의도와 재시도(PRO-75, APP-1559). 새 열만 더하고 기존 값을 덮지 않습니다. 되돌리려면 세 열과 인덱스·CHECK 를 지우면 됩니다.
-- 삭제는 「의도 기록(key_deletion_requested_at) → PG 삭제(TX 밖) → 암호문 NULL」이고 거래 기록(승인·환불 행)은 지우지 않습니다.
-- 지문(billing_key_fingerprint)은 같은 원격 키를 가리키는 수단을 찾으려고 남깁니다(같은 카드는 같은 키, 지우기 직전에 다른 살아 있는 수단을 본다).

ALTER TABLE billing_payment_methods
  ADD COLUMN key_deletion_requested_at TIMESTAMPTZ,
  ADD COLUMN key_deletion_next_at      TIMESTAMPTZ,
  ADD COLUMN key_deletion_attempts     INTEGER NOT NULL DEFAULT 0,
  ADD CONSTRAINT ck_billing_payment_methods_key_deletion CHECK (
    key_deletion_attempts >= 0
      AND (key_deletion_requested_at IS NOT NULL OR key_deletion_next_at IS NULL)
      AND (key_deletion_requested_at IS NULL OR status <> 'ACTIVE'));

-- 삭제 worker: 의도가 있고 아직 암호문이 남은 것만
CREATE INDEX ix_billing_payment_methods_key_deletion
  ON billing_payment_methods (key_deletion_next_at, id) WHERE key_deletion_requested_at IS NOT NULL AND billing_key_ciphertext IS NOT NULL;
