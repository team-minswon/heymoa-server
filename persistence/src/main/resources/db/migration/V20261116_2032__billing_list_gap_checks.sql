-- APP-1658: 반대 방향 거래 대사. 우리 쪽 SUCCEEDED 승인·환불의 짝이 PG 거래 목록에 없을 때 단건 조회로 확인한 결과를 대상마다 한 번만 적는다.
-- 대상(승인 또는 환불) 하나에 한 행이라, 같은 날을 다시 읽어도 같은 대상을 다시 조회하거나 다시 격리하지 않는다. 운영자가 격리(수동 확인)를
-- 풀어도 이 행이 남아 있어 다시 세우지 않는다. 조회가 결과 불명(PG 에 닿지 못함)이면 행을 적지 않고 다음 수집이 다시 본다.
-- FK 는 다른 billing 표처럼 RESTRICT 다(결제 행은 지워지지 않는다).
-- 새 표만 더한다(기존 값을 덮지 않는다). 되돌릴 때: 표를 지운다. 확인한 기록만 사라지고 승인·환불·수동 확인 플래그는 그대로이며, 다음 수집이
-- 창(어제부터 3일) 안의 대상을 다시 확인한다.
CREATE TABLE billing_list_gap_checks
(
  id                  VARCHAR(13) NOT NULL,
  payment_attempt_id  VARCHAR(13),
  refund_id           VARCHAR(13),
  -- 확인한 근거 날짜(한국 날짜). 승인은 승인일, 환불은 완료일이다
  day                 DATE        NOT NULL,
  -- FOUND: 목록에는 없지만 단건 조회가 같은 사실을 확인했다(목록 누락). QUARANTINED: 조회가 없다고 했거나 다른 사실을 줘 수동 확인을 세웠다
  outcome             VARCHAR(20) NOT NULL,
  reason              VARCHAR(40),
  checked_at          TIMESTAMPTZ NOT NULL,
  CONSTRAINT pk_billing_list_gap_checks PRIMARY KEY (id),
  CONSTRAINT fk_billing_list_gap_checks_attempt FOREIGN KEY (payment_attempt_id)
    REFERENCES billing_payment_attempts (id) ON DELETE RESTRICT,
  CONSTRAINT fk_billing_list_gap_checks_refund FOREIGN KEY (refund_id)
    REFERENCES billing_refunds (id) ON DELETE RESTRICT,
  CONSTRAINT ck_billing_list_gap_checks_subject CHECK (num_nonnulls(payment_attempt_id, refund_id) = 1),
  CONSTRAINT ck_billing_list_gap_checks_outcome CHECK (outcome IN ('FOUND', 'QUARANTINED')),
  CONSTRAINT ck_billing_list_gap_checks_reason CHECK (outcome = 'FOUND' OR reason IS NOT NULL)
);

CREATE UNIQUE INDEX uq_billing_list_gap_checks_attempt
  ON billing_list_gap_checks (payment_attempt_id) WHERE payment_attempt_id IS NOT NULL;
CREATE UNIQUE INDEX uq_billing_list_gap_checks_refund
  ON billing_list_gap_checks (refund_id) WHERE refund_id IS NOT NULL;
