-- 결제 이상 감시(PRO-75, APP-1575)가 복구 tick(30초)마다 세는 수동 확인 대기 셋의 부분 인덱스. 평소 0건이라 인덱스도 비어 있다.
-- 새 인덱스만 만들고 기존 행·열을 건드리지 않는다. 되돌리려면 세 인덱스를 DROP 하면 된다(감시 질의는 순차 읽기로 돌아간다).

CREATE INDEX ix_billing_setups_unrecoverable ON billing_setups (id) WHERE status = 'ISSUE_UNRECOVERABLE';
CREATE INDEX ix_billing_remote_transactions_quarantined ON billing_remote_transactions (id) WHERE status = 'QUARANTINED';
CREATE INDEX ix_billing_payment_methods_key_deletion_review
  ON billing_payment_methods (id) WHERE key_deletion_manual_review;
