-- 거래 대사의 적용 절반(PRO-75, APP-1561). 적용 대기(PENDING_APPLY) staging 행을 작업자가 집는 claim 열과 종결 상태를 더한다.
-- 새 열은 모두 NULL 허용이거나 기본값이 있어 기존 행을 고치지 않는다(PENDING_APPLY 의 next_apply_at NULL 은 「지금 집어도 된다」).
-- 되돌릴 때는 새 상태(APPLYING·APPLIED) 행이 없는지 보고 열·인덱스를 DROP 한 뒤 원 CHECK 를 되살린다.
--
-- 작업 흐름: claim TX(PENDING_APPLY → APPLYING, claim_generation+1, lease_until) → PG 단건 조회(TX 밖) → 결과 TX(claim_generation 이
-- 그대로일 때만 APPLIED·QUARANTINED, 다시 볼 것은 PENDING_APPLY + next_apply_at). claim_generation 이 조회 횟수이고 한도는 설정이 정한다.
ALTER TABLE billing_remote_transactions
  ADD COLUMN claim_generation BIGINT NOT NULL DEFAULT 0,
  ADD COLUMN lease_until      TIMESTAMPTZ,
  ADD COLUMN next_apply_at    TIMESTAMPTZ,
  -- 적용의 종결 까닭: APPLIED 면 EFFECT_APPLIED·ALREADY_SETTLED, 적용이 격리했으면 LOOKUP_MISMATCH·LOOKUP_EXHAUSTED·APPLY_CONTRADICTION.
  -- reason(UNKNOWN_APPROVAL·UNKNOWN_CANCEL)은 분류의 까닭이라 그대로 둔다
  ADD COLUMN apply_code       VARCHAR(40),
  ADD COLUMN applied_at       TIMESTAMPTZ;

ALTER TABLE billing_remote_transactions DROP CONSTRAINT ck_billing_remote_transactions_status;
ALTER TABLE billing_remote_transactions
  ADD CONSTRAINT ck_billing_remote_transactions_status CHECK (
    status IN ('RECEIVED', 'MATCHED', 'PENDING_APPLY', 'APPLYING', 'APPLIED', 'QUARANTINED')),
  ADD CONSTRAINT ck_billing_remote_transactions_applying CHECK (status <> 'APPLYING' OR lease_until IS NOT NULL),
  ADD CONSTRAINT ck_billing_remote_transactions_applied CHECK (
    status <> 'APPLIED' OR (applied_at IS NOT NULL AND apply_code IS NOT NULL AND matched_attempt_id IS NOT NULL)),
  ADD CONSTRAINT ck_billing_remote_transactions_claim CHECK (claim_generation >= 0);

-- 적용 tick: 예정 시각이 된 PENDING_APPLY, 리스가 지난 APPLYING
CREATE INDEX ix_billing_remote_transactions_apply_due
  ON billing_remote_transactions (next_apply_at, id) WHERE status = 'PENDING_APPLY';
CREATE INDEX ix_billing_remote_transactions_apply_lease
  ON billing_remote_transactions (lease_until, id) WHERE status = 'APPLYING';
