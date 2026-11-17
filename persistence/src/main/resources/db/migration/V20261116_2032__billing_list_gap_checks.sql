CREATE TABLE billing_list_gap_checks
(
  id                  VARCHAR(13) NOT NULL,
  payment_attempt_id  VARCHAR(13),
  refund_id           VARCHAR(13),
  day                 DATE        NOT NULL,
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
