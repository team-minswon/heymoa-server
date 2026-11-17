CREATE TABLE billing_subscriptions
(
  id                        VARCHAR(13)  NOT NULL,
  workspace_id              VARCHAR(13)  NOT NULL,
  workspace_name_snapshot   VARCHAR(100) NOT NULL,
  active_contract_id        VARCHAR(13),
  status                    VARCHAR(20)  NOT NULL,
  closed_reason             VARCHAR(30),
  plan_code                 VARCHAR(40),
  policy_version            VARCHAR(40),
  next_cycle_number         BIGINT       NOT NULL,
  billing_anchor_day        SMALLINT,
  billing_anchor_local_time TIME(0),
  billing_zone              VARCHAR(40),
  current_period_start      TIMESTAMPTZ,
  current_period_end        TIMESTAMPTZ,
  current_paid_cycle_id     VARCHAR(13),
  cancel_at_period_end      BOOLEAN      NOT NULL,
  accept_new_grants         BOOLEAN      NOT NULL,
  charge_generation         BIGINT       NOT NULL,
  version                   BIGINT       NOT NULL,
  created_at                TIMESTAMPTZ  NOT NULL,
  updated_at                TIMESTAMPTZ  NOT NULL,
  CONSTRAINT pk_billing_subscriptions PRIMARY KEY (id),
  CONSTRAINT uq_billing_subscriptions_workspace UNIQUE (workspace_id),
  CONSTRAINT ck_billing_subscriptions_status CHECK (status IN ('FREE', 'ACTIVE', 'ENDED')),
  CONSTRAINT ck_billing_subscriptions_closed CHECK ((status = 'ENDED') = (closed_reason IS NOT NULL)),
  CONSTRAINT ck_billing_subscriptions_plan CHECK (status = 'FREE' OR plan_code IS NOT NULL),
  CONSTRAINT ck_billing_subscriptions_counters CHECK (next_cycle_number >= 1 AND charge_generation >= 0 AND version >= 0),
  CONSTRAINT ck_billing_subscriptions_anchor CHECK (
    (billing_anchor_day IS NULL AND billing_anchor_local_time IS NULL AND billing_zone IS NULL)
      OR (billing_anchor_day IS NOT NULL AND billing_anchor_local_time IS NOT NULL AND billing_zone IS NOT NULL
          AND billing_anchor_day BETWEEN 1 AND 31)),
  CONSTRAINT ck_billing_subscriptions_period CHECK (
    (current_period_start IS NULL AND current_period_end IS NULL)
      OR (current_period_start IS NOT NULL AND current_period_end IS NOT NULL
          AND current_period_start < current_period_end))
);

CREATE TABLE billing_contracts
(
  id              VARCHAR(13)  NOT NULL,
  subscription_id VARCHAR(13)  NOT NULL,
  provider        VARCHAR(20)  NOT NULL,
  mode            VARCHAR(10)  NOT NULL,
  merchant_id     VARCHAR(100) NOT NULL,
  created_at      TIMESTAMPTZ  NOT NULL,
  updated_at      TIMESTAMPTZ  NOT NULL,
  CONSTRAINT pk_billing_contracts PRIMARY KEY (id),
  CONSTRAINT fk_billing_contracts_subscription FOREIGN KEY (subscription_id)
    REFERENCES billing_subscriptions (id) ON DELETE RESTRICT,
  CONSTRAINT uq_billing_contracts_root UNIQUE (id, subscription_id),
  CONSTRAINT uq_billing_contracts_scope UNIQUE (id, subscription_id, provider, mode, merchant_id),
  CONSTRAINT ck_billing_contracts_provider CHECK (provider IN ('FAKE', 'NICEPAY')),
  CONSTRAINT ck_billing_contracts_mode CHECK (mode IN ('TEST', 'LIVE'))
);

CREATE TABLE billing_cycles
(
  id                     VARCHAR(13) NOT NULL,
  subscription_id        VARCHAR(13) NOT NULL,
  contract_id            VARCHAR(13) NOT NULL,
  cycle_number           BIGINT      NOT NULL,
  kind                   VARCHAR(20) NOT NULL,
  status                 VARCHAR(20) NOT NULL,
  scheduled_period_start TIMESTAMPTZ,
  scheduled_period_end   TIMESTAMPTZ,
  period_start           TIMESTAMPTZ,
  period_end             TIMESTAMPTZ,
  amount_krw             BIGINT      NOT NULL,
  currency               VARCHAR(3)  NOT NULL,
  plan_code              VARCHAR(40) NOT NULL,
  policy_version         VARCHAR(40) NOT NULL,
  plan_snapshot          JSONB       NOT NULL,
  created_at             TIMESTAMPTZ NOT NULL,
  updated_at             TIMESTAMPTZ NOT NULL,
  CONSTRAINT pk_billing_cycles PRIMARY KEY (id),
  CONSTRAINT fk_billing_cycles_contract FOREIGN KEY (contract_id, subscription_id)
    REFERENCES billing_contracts (id, subscription_id) ON DELETE RESTRICT,
  CONSTRAINT uq_billing_cycles_root UNIQUE (id, subscription_id),
  CONSTRAINT uq_billing_cycles_contract UNIQUE (id, subscription_id, contract_id),
  CONSTRAINT uq_billing_cycles_number UNIQUE (subscription_id, cycle_number),
  CONSTRAINT ck_billing_cycles_kind CHECK (kind IN ('PURCHASE', 'RENEWAL')),
  CONSTRAINT ck_billing_cycles_status CHECK (status IN ('OPEN', 'PAID', 'ABANDONED', 'REFUNDED')),
  CONSTRAINT ck_billing_cycles_amount CHECK (amount_krw > 0 AND currency = 'KRW' AND cycle_number >= 1),
  CONSTRAINT ck_billing_cycles_scheduled CHECK (
    (scheduled_period_start IS NULL AND scheduled_period_end IS NULL)
      OR (scheduled_period_start IS NOT NULL AND scheduled_period_end IS NOT NULL
          AND scheduled_period_start < scheduled_period_end)),
  CONSTRAINT ck_billing_cycles_renewal CHECK (kind <> 'RENEWAL' OR scheduled_period_start IS NOT NULL),
  CONSTRAINT ck_billing_cycles_period CHECK (
    (period_start IS NULL AND period_end IS NULL)
      OR (period_start IS NOT NULL AND period_end IS NOT NULL AND period_start < period_end)),
  CONSTRAINT ck_billing_cycles_settled CHECK (status NOT IN ('PAID', 'REFUNDED') OR period_start IS NOT NULL)
);

CREATE UNIQUE INDEX uq_billing_cycles_open ON billing_cycles (subscription_id) WHERE status = 'OPEN';
CREATE UNIQUE INDEX uq_billing_cycles_renewal_period
  ON billing_cycles (subscription_id, scheduled_period_start) WHERE kind = 'RENEWAL';

ALTER TABLE billing_subscriptions
  ADD CONSTRAINT fk_billing_subscriptions_active_contract FOREIGN KEY (active_contract_id, id)
    REFERENCES billing_contracts (id, subscription_id) ON DELETE RESTRICT,
  ADD CONSTRAINT fk_billing_subscriptions_paid_cycle FOREIGN KEY (current_paid_cycle_id, id)
    REFERENCES billing_cycles (id, subscription_id) ON DELETE RESTRICT;

CREATE TABLE billing_payment_methods
(
  id                         VARCHAR(13)  NOT NULL,
  subscription_id            VARCHAR(13)  NOT NULL,
  contract_id                VARCHAR(13)  NOT NULL,
  provider                   VARCHAR(20)  NOT NULL,
  mode                       VARCHAR(10)  NOT NULL,
  merchant_id                VARCHAR(100) NOT NULL,
  payer_user_id              VARCHAR(13)  NOT NULL,
  method_version             BIGINT       NOT NULL,
  billing_key_ciphertext     BYTEA,
  status                     VARCHAR(20)  NOT NULL,
  consent_version            VARCHAR(40)  NOT NULL,
  consented_at               TIMESTAMPTZ  NOT NULL,
  masked_card_snapshot       JSONB,
  created_at                 TIMESTAMPTZ  NOT NULL,
  updated_at                 TIMESTAMPTZ  NOT NULL,
  key_deletion_requested_at  TIMESTAMPTZ,
  key_deletion_next_at       TIMESTAMPTZ,
  key_deletion_attempts      INTEGER      NOT NULL DEFAULT 0,
  key_deletion_manual_review BOOLEAN      NOT NULL DEFAULT false,
  CONSTRAINT pk_billing_payment_methods PRIMARY KEY (id),
  CONSTRAINT fk_billing_payment_methods_contract FOREIGN KEY (contract_id, subscription_id, provider, mode, merchant_id)
    REFERENCES billing_contracts (id, subscription_id, provider, mode, merchant_id) ON DELETE RESTRICT,
  CONSTRAINT uq_billing_payment_methods_contract UNIQUE (id, subscription_id, contract_id),
  CONSTRAINT uq_billing_payment_methods_version UNIQUE (subscription_id, method_version),
  CONSTRAINT ck_billing_payment_methods_status CHECK (status IN ('CANDIDATE', 'ACTIVE', 'RETIRED', 'REVOKED')),
  CONSTRAINT ck_billing_payment_methods_key CHECK (status <> 'ACTIVE' OR billing_key_ciphertext IS NOT NULL),
  CONSTRAINT ck_billing_payment_methods_version CHECK (method_version >= 1),
  CONSTRAINT ck_billing_payment_methods_key_deletion CHECK (
    key_deletion_attempts >= 0
      AND (key_deletion_requested_at IS NOT NULL OR key_deletion_next_at IS NULL)
      AND (key_deletion_requested_at IS NULL OR status <> 'ACTIVE'))
);

CREATE UNIQUE INDEX uq_billing_payment_methods_active
  ON billing_payment_methods (subscription_id) WHERE status = 'ACTIVE';
CREATE INDEX ix_billing_payment_methods_key_deletion
  ON billing_payment_methods (key_deletion_next_at, id) WHERE key_deletion_requested_at IS NOT NULL AND billing_key_ciphertext IS NOT NULL;
CREATE INDEX ix_billing_payment_methods_payer ON billing_payment_methods (payer_user_id);
CREATE INDEX ix_billing_payment_methods_key_deletion_review
  ON billing_payment_methods (id) WHERE key_deletion_manual_review;

CREATE TABLE billing_setups
(
  id                         VARCHAR(13) NOT NULL,
  subscription_id            VARCHAR(13) NOT NULL,
  contract_id                VARCHAR(13) NOT NULL,
  actor_user_id              VARCHAR(13) NOT NULL,
  purpose                    VARCHAR(20) NOT NULL,
  purchase_cycle_id          VARCHAR(13),
  status                     VARCHAR(30) NOT NULL,
  expires_at                 TIMESTAMPTZ NOT NULL,
  issued_method_id           VARCHAR(13),
  issued_at                  TIMESTAMPTZ,
  charge_generation_snapshot BIGINT      NOT NULL,
  product_version            VARCHAR(40) NOT NULL,
  agreement_version          VARCHAR(40) NOT NULL,
  amount_krw                 BIGINT      NOT NULL,
  agreement_snapshot         JSONB       NOT NULL,
  test_payment_notice        VARCHAR(40),
  lease_until                TIMESTAMPTZ,
  created_at                 TIMESTAMPTZ NOT NULL,
  updated_at                 TIMESTAMPTZ NOT NULL,
  failure_code               VARCHAR(64),
  CONSTRAINT pk_billing_setups PRIMARY KEY (id),
  CONSTRAINT fk_billing_setups_contract FOREIGN KEY (contract_id, subscription_id)
    REFERENCES billing_contracts (id, subscription_id) ON DELETE RESTRICT,
  CONSTRAINT fk_billing_setups_purchase_cycle FOREIGN KEY (purchase_cycle_id, subscription_id, contract_id)
    REFERENCES billing_cycles (id, subscription_id, contract_id) ON DELETE RESTRICT,
  CONSTRAINT fk_billing_setups_issued_method FOREIGN KEY (issued_method_id, subscription_id, contract_id)
    REFERENCES billing_payment_methods (id, subscription_id, contract_id) ON DELETE RESTRICT,
  CONSTRAINT ck_billing_setups_purpose CHECK (purpose IN ('PURCHASE', 'REPLACE')),
  CONSTRAINT ck_billing_setups_status CHECK (status IN (
    'CREATED', 'ISSUING', 'ISSUED', 'ISSUE_REJECTED', 'ISSUE_UNKNOWN', 'CANCELED', 'EXPIRED')),
  CONSTRAINT ck_billing_setups_replace CHECK (purpose <> 'REPLACE' OR purchase_cycle_id IS NULL),
  CONSTRAINT ck_billing_setups_issued CHECK (status <> 'ISSUED' OR (issued_method_id IS NOT NULL AND issued_at IS NOT NULL)),
  CONSTRAINT ck_billing_setups_amount CHECK (amount_krw > 0 AND charge_generation_snapshot >= 0)
);

CREATE UNIQUE INDEX uq_billing_setups_in_progress
  ON billing_setups (subscription_id) WHERE status IN ('CREATED', 'ISSUING');
CREATE INDEX ix_billing_setups_lease ON billing_setups (lease_until, id) WHERE status = 'ISSUING';
CREATE INDEX ix_billing_setups_expiry ON billing_setups (expires_at, id) WHERE status = 'CREATED';

CREATE TABLE billing_payment_attempts
(
  id                         VARCHAR(13)  NOT NULL,
  subscription_id            VARCHAR(13)  NOT NULL,
  cycle_id                   VARCHAR(13)  NOT NULL,
  contract_id                VARCHAR(13)  NOT NULL,
  provider                   VARCHAR(20)  NOT NULL,
  mode                       VARCHAR(10)  NOT NULL,
  merchant_id                VARCHAR(100) NOT NULL,
  payment_method_id          VARCHAR(13)  NOT NULL,
  method_version             BIGINT       NOT NULL,
  attempt_number             INTEGER      NOT NULL,
  order_id                   VARCHAR(64)  NOT NULL,
  payment_key                TEXT,
  approved_at                TIMESTAMPTZ,
  amount_krw                 BIGINT       NOT NULL,
  currency                   VARCHAR(3)   NOT NULL,
  order_name                 VARCHAR(100) NOT NULL,
  status                     VARCHAR(20)  NOT NULL,
  charge_generation_snapshot BIGINT       NOT NULL,
  claim_generation           BIGINT       NOT NULL,
  first_dispatched_at        TIMESTAMPTZ,
  completed_at               TIMESTAMPTZ,
  next_attempt_at            TIMESTAMPTZ,
  lease_until                TIMESTAMPTZ,
  requires_manual_review     BOOLEAN      NOT NULL,
  error_code                 VARCHAR(100),
  receipt_url                VARCHAR(200),
  created_at                 TIMESTAMPTZ  NOT NULL,
  updated_at                 TIMESTAMPTZ  NOT NULL,
  CONSTRAINT pk_billing_payment_attempts PRIMARY KEY (id),
  CONSTRAINT fk_billing_payment_attempts_cycle FOREIGN KEY (cycle_id, subscription_id, contract_id)
    REFERENCES billing_cycles (id, subscription_id, contract_id) ON DELETE RESTRICT,
  CONSTRAINT fk_billing_payment_attempts_method FOREIGN KEY (payment_method_id, subscription_id, contract_id)
    REFERENCES billing_payment_methods (id, subscription_id, contract_id) ON DELETE RESTRICT,
  CONSTRAINT fk_billing_payment_attempts_contract FOREIGN KEY (contract_id, subscription_id, provider, mode, merchant_id)
    REFERENCES billing_contracts (id, subscription_id, provider, mode, merchant_id) ON DELETE RESTRICT,
  CONSTRAINT uq_billing_payment_attempts_root UNIQUE (id, subscription_id),
  CONSTRAINT uq_billing_payment_attempts_contract UNIQUE (id, subscription_id, contract_id),
  CONSTRAINT uq_billing_payment_attempts_number UNIQUE (cycle_id, attempt_number),
  CONSTRAINT uq_billing_payment_attempts_order UNIQUE (provider, mode, merchant_id, order_id),
  CONSTRAINT ck_billing_payment_attempts_status CHECK (status IN ('PENDING', 'PROCESSING', 'UNKNOWN', 'SUCCEEDED', 'FAILED')),
  CONSTRAINT ck_billing_payment_attempts_values CHECK (
    attempt_number >= 1 AND amount_krw > 0 AND currency = 'KRW' AND char_length(order_id) >= 1 AND claim_generation >= 0),
  CONSTRAINT ck_billing_payment_attempts_succeeded CHECK (
    status <> 'SUCCEEDED' OR (payment_key IS NOT NULL AND approved_at IS NOT NULL AND completed_at IS NOT NULL)),
  CONSTRAINT ck_billing_payment_attempts_processing CHECK (status <> 'PROCESSING' OR lease_until IS NOT NULL)
);

CREATE UNIQUE INDEX uq_billing_payment_attempts_payment
  ON billing_payment_attempts (provider, mode, merchant_id, payment_key) WHERE payment_key IS NOT NULL;
CREATE UNIQUE INDEX uq_billing_payment_attempts_effect_slot
  ON billing_payment_attempts (cycle_id) WHERE status IN ('PENDING', 'PROCESSING', 'UNKNOWN', 'SUCCEEDED');
CREATE INDEX ix_billing_payment_attempts_due
  ON billing_payment_attempts (next_attempt_at, id) WHERE status IN ('PENDING', 'UNKNOWN');
CREATE INDEX ix_billing_payment_attempts_lease
  ON billing_payment_attempts (lease_until, id) WHERE status = 'PROCESSING';
CREATE INDEX ix_billing_payment_attempts_unsettled
  ON billing_payment_attempts (subscription_id)
  WHERE status IN ('PENDING', 'PROCESSING', 'UNKNOWN') OR requires_manual_review;

CREATE TABLE billing_commands
(
  id                  VARCHAR(13)  NOT NULL,
  subscription_id     VARCHAR(13)  NOT NULL,
  actor_user_id       VARCHAR(13)  NOT NULL,
  operation           VARCHAR(40)  NOT NULL,
  request_key         VARCHAR(100) NOT NULL,
  request_fingerprint BYTEA        NOT NULL,
  result_id           VARCHAR(13)  NOT NULL,
  created_at          TIMESTAMPTZ  NOT NULL,
  updated_at          TIMESTAMPTZ  NOT NULL,
  CONSTRAINT pk_billing_commands PRIMARY KEY (id),
  CONSTRAINT fk_billing_commands_subscription FOREIGN KEY (subscription_id)
    REFERENCES billing_subscriptions (id) ON DELETE RESTRICT,
  CONSTRAINT uq_billing_commands_request UNIQUE (actor_user_id, subscription_id, operation, request_key)
);

CREATE TABLE billing_entitlement_grants
(
  id                        VARCHAR(13)  NOT NULL,
  subscription_id           VARCHAR(13)  NOT NULL,
  source_kind               VARCHAR(20)  NOT NULL,
  source_key                VARCHAR(128) NOT NULL,
  source_payment_attempt_id VARCHAR(13),
  starts_at                 TIMESTAMPTZ  NOT NULL,
  ends_at                   TIMESTAMPTZ  NOT NULL,
  status                    VARCHAR(20)  NOT NULL,
  revoked_at                TIMESTAMPTZ,
  recording_allowance_ms    BIGINT,
  policy_version            VARCHAR(40)  NOT NULL,
  created_at                TIMESTAMPTZ  NOT NULL,
  updated_at                TIMESTAMPTZ  NOT NULL,
  CONSTRAINT pk_billing_entitlement_grants PRIMARY KEY (id),
  CONSTRAINT fk_billing_entitlement_grants_subscription FOREIGN KEY (subscription_id)
    REFERENCES billing_subscriptions (id) ON DELETE RESTRICT,
  CONSTRAINT fk_billing_entitlement_grants_attempt FOREIGN KEY (source_payment_attempt_id, subscription_id)
    REFERENCES billing_payment_attempts (id, subscription_id) ON DELETE RESTRICT,
  CONSTRAINT uq_billing_entitlement_grants_source UNIQUE (subscription_id, source_kind, source_key),
  CONSTRAINT ck_billing_entitlement_grants_kind CHECK (source_kind IN ('FREE', 'PAID', 'RENEWAL_PENDING')),
  CONSTRAINT ck_billing_entitlement_grants_status CHECK (status IN ('ACTIVE', 'REVOKED')),
  CONSTRAINT ck_billing_entitlement_grants_revoked CHECK ((status = 'REVOKED') = (revoked_at IS NOT NULL)),
  CONSTRAINT ck_billing_entitlement_grants_range CHECK (starts_at < ends_at),
  CONSTRAINT ck_billing_entitlement_grants_paid CHECK (
    source_kind <> 'PAID'
      OR (source_payment_attempt_id IS NOT NULL AND ends_at IS NOT NULL
          AND (recording_allowance_ms IS NULL OR recording_allowance_ms > 0))),
  CONSTRAINT ck_billing_entitlement_grants_allowance CHECK (
    (source_kind IN ('PAID', 'RENEWAL_PENDING') OR recording_allowance_ms IS NOT NULL)
      AND (recording_allowance_ms IS NULL OR recording_allowance_ms >= 0)
      AND (source_kind <> 'FREE' OR recording_allowance_ms > 0)),
  CONSTRAINT ck_billing_entitlement_grants_renewal_pending CHECK (
    source_kind <> 'RENEWAL_PENDING' OR (source_payment_attempt_id IS NULL AND ends_at IS NOT NULL))
);

CREATE UNIQUE INDEX uq_billing_entitlement_grants_attempt
  ON billing_entitlement_grants (source_payment_attempt_id) WHERE source_payment_attempt_id IS NOT NULL;
CREATE INDEX ix_billing_entitlement_grants_active
  ON billing_entitlement_grants (subscription_id, starts_at) WHERE status = 'ACTIVE';

CREATE TABLE billing_usage_periods
(
  id                VARCHAR(13) NOT NULL,
  subscription_id   VARCHAR(13) NOT NULL,
  grant_id          VARCHAR(13) NOT NULL,
  allowance_samples BIGINT,
  used_samples      BIGINT      NOT NULL,
  created_at        TIMESTAMPTZ NOT NULL,
  updated_at        TIMESTAMPTZ NOT NULL,
  CONSTRAINT pk_billing_usage_periods PRIMARY KEY (id),
  CONSTRAINT fk_billing_usage_periods_subscription FOREIGN KEY (subscription_id)
    REFERENCES billing_subscriptions (id) ON DELETE RESTRICT,
  CONSTRAINT fk_billing_usage_periods_grant FOREIGN KEY (grant_id)
    REFERENCES billing_entitlement_grants (id) ON DELETE RESTRICT,
  CONSTRAINT uq_billing_usage_periods_grant UNIQUE (grant_id),
  CONSTRAINT ck_billing_usage_periods_values CHECK (
    (allowance_samples IS NULL OR allowance_samples >= 0) AND used_samples >= 0)
);

CREATE TABLE billing_usage_sessions
(
  session_id       VARCHAR(13) NOT NULL,
  workspace_id     VARCHAR(13) NOT NULL,
  usage_period_id  VARCHAR(13) NOT NULL,
  counted_samples  BIGINT      NOT NULL,
  created_at       TIMESTAMPTZ NOT NULL,
  updated_at       TIMESTAMPTZ NOT NULL,
  CONSTRAINT pk_billing_usage_sessions PRIMARY KEY (session_id),
  CONSTRAINT fk_billing_usage_sessions_period FOREIGN KEY (usage_period_id)
    REFERENCES billing_usage_periods (id) ON DELETE RESTRICT,
  CONSTRAINT ck_billing_usage_sessions_values CHECK (counted_samples >= 0)
);

CREATE INDEX ix_billing_usage_sessions_period ON billing_usage_sessions (usage_period_id);

CREATE TABLE billing_refunds
(
  id                       VARCHAR(13)  NOT NULL,
  subscription_id          VARCHAR(13)  NOT NULL,
  contract_id              VARCHAR(13)  NOT NULL,
  payment_attempt_id       VARCHAR(13)  NOT NULL,
  provider                 VARCHAR(20)  NOT NULL,
  mode                     VARCHAR(10)  NOT NULL,
  merchant_id              VARCHAR(100) NOT NULL,
  amount_krw               BIGINT       NOT NULL,
  origin                   VARCHAR(20)  NOT NULL,
  status                   VARCHAR(20)  NOT NULL,
  idempotency_key          VARCHAR(300),
  remote_transaction_key   TEXT,
  reason_code              VARCHAR(100) NOT NULL,
  requested_by_user_id     VARCHAR(13),
  first_dispatched_at      TIMESTAMPTZ,
  next_attempt_at          TIMESTAMPTZ,
  lease_until              TIMESTAMPTZ,
  claim_generation         BIGINT       NOT NULL,
  completed_at             TIMESTAMPTZ,
  requires_manual_review   BOOLEAN      NOT NULL,
  error_code               VARCHAR(100),
  created_at               TIMESTAMPTZ  NOT NULL,
  updated_at               TIMESTAMPTZ  NOT NULL,
  reason_note              VARCHAR(500),
  CONSTRAINT pk_billing_refunds PRIMARY KEY (id),
  CONSTRAINT fk_billing_refunds_attempt FOREIGN KEY (payment_attempt_id, subscription_id, contract_id)
    REFERENCES billing_payment_attempts (id, subscription_id, contract_id) ON DELETE RESTRICT,
  CONSTRAINT fk_billing_refunds_contract FOREIGN KEY (contract_id, subscription_id, provider, mode, merchant_id)
    REFERENCES billing_contracts (id, subscription_id, provider, mode, merchant_id) ON DELETE RESTRICT,
  CONSTRAINT ck_billing_refunds_status CHECK (status IN ('PENDING', 'PROCESSING', 'UNKNOWN', 'SUCCEEDED', 'FAILED')),
  CONSTRAINT ck_billing_refunds_origin CHECK (origin IN ('OPERATOR', 'RECONCILIATION', 'COMPENSATION')),
  CONSTRAINT ck_billing_refunds_values CHECK (amount_krw > 0 AND claim_generation >= 0),
  CONSTRAINT ck_billing_refunds_operator CHECK (
    origin <> 'OPERATOR' OR (requested_by_user_id IS NOT NULL AND idempotency_key IS NOT NULL)),
  CONSTRAINT ck_billing_refunds_compensation CHECK (
    origin <> 'COMPENSATION' OR (requested_by_user_id IS NULL AND idempotency_key IS NOT NULL)),
  CONSTRAINT ck_billing_refunds_reconciliation CHECK (
    origin <> 'RECONCILIATION' OR (status = 'SUCCEEDED' AND remote_transaction_key IS NOT NULL)),
  CONSTRAINT ck_billing_refunds_succeeded CHECK (
    status <> 'SUCCEEDED' OR (remote_transaction_key IS NOT NULL AND completed_at IS NOT NULL)),
  CONSTRAINT ck_billing_refunds_completed CHECK ((status IN ('SUCCEEDED', 'FAILED')) = (completed_at IS NOT NULL)),
  CONSTRAINT ck_billing_refunds_processing CHECK (status <> 'PROCESSING' OR lease_until IS NOT NULL)
);

CREATE UNIQUE INDEX uq_billing_refunds_effect_slot
  ON billing_refunds (payment_attempt_id) WHERE status IN ('PENDING', 'PROCESSING', 'UNKNOWN', 'SUCCEEDED');
CREATE UNIQUE INDEX uq_billing_refunds_remote_transaction
  ON billing_refunds (provider, mode, merchant_id, remote_transaction_key) WHERE remote_transaction_key IS NOT NULL;
CREATE UNIQUE INDEX uq_billing_refunds_idempotency_key
  ON billing_refunds (provider, mode, merchant_id, idempotency_key) WHERE idempotency_key IS NOT NULL;
CREATE INDEX ix_billing_refunds_due ON billing_refunds (next_attempt_at, id) WHERE status IN ('PENDING', 'UNKNOWN');
CREATE INDEX ix_billing_refunds_lease ON billing_refunds (lease_until, id) WHERE status = 'PROCESSING';
CREATE INDEX ix_billing_refunds_unsettled
  ON billing_refunds (subscription_id)
  WHERE status IN ('PENDING', 'PROCESSING', 'UNKNOWN') OR requires_manual_review;

CREATE TABLE billing_remote_transactions
(
  id                       VARCHAR(13)  NOT NULL,
  provider                 VARCHAR(20)  NOT NULL,
  mode                     VARCHAR(10)  NOT NULL,
  merchant_id              VARCHAR(100) NOT NULL,
  remote_record_key        TEXT         NOT NULL,
  payment_key              TEXT,
  order_id                 VARCHAR(64),
  remote_status            VARCHAR(40)  NOT NULL,
  occurred_at              TIMESTAMPTZ  NOT NULL,
  amount                   BIGINT       NOT NULL,
  currency                 VARCHAR(3)   NOT NULL,
  financial_fingerprint    VARCHAR(64)  NOT NULL,
  conflicting_fingerprint  VARCHAR(64),
  safe_payload             JSONB        NOT NULL,
  status                   VARCHAR(20)  NOT NULL,
  reason                   VARCHAR(40),
  matched_attempt_id       VARCHAR(13),
  matched_subscription_id  VARCHAR(13),
  matched_contract_id      VARCHAR(13),
  matched_refund_id        VARCHAR(13),
  classified_at            TIMESTAMPTZ,
  created_at               TIMESTAMPTZ  NOT NULL,
  updated_at               TIMESTAMPTZ  NOT NULL,
  claim_generation         BIGINT       NOT NULL DEFAULT 0,
  lease_until              TIMESTAMPTZ,
  next_apply_at            TIMESTAMPTZ,
  apply_code               VARCHAR(40),
  applied_at               TIMESTAMPTZ,
  CONSTRAINT pk_billing_remote_transactions PRIMARY KEY (id),
  CONSTRAINT uq_billing_remote_transactions_key UNIQUE (provider, mode, merchant_id, remote_record_key),
  CONSTRAINT fk_billing_remote_transactions_attempt FOREIGN KEY (matched_attempt_id, matched_subscription_id, matched_contract_id)
    REFERENCES billing_payment_attempts (id, subscription_id, contract_id) ON DELETE RESTRICT,
  CONSTRAINT fk_billing_remote_transactions_contract
    FOREIGN KEY (matched_contract_id, matched_subscription_id, provider, mode, merchant_id)
    REFERENCES billing_contracts (id, subscription_id, provider, mode, merchant_id) ON DELETE RESTRICT,
  CONSTRAINT fk_billing_remote_transactions_refund FOREIGN KEY (matched_refund_id)
    REFERENCES billing_refunds (id) ON DELETE RESTRICT,
  CONSTRAINT ck_billing_remote_transactions_status CHECK (
    status IN ('RECEIVED', 'MATCHED', 'PENDING_APPLY', 'APPLYING', 'APPLIED', 'QUARANTINED')),
  CONSTRAINT ck_billing_remote_transactions_values CHECK (
    char_length(remote_record_key) >= 1 AND char_length(financial_fingerprint) = 64
      AND (payment_key IS NOT NULL OR order_id IS NOT NULL)),
  CONSTRAINT ck_billing_remote_transactions_match CHECK (
    (matched_attempt_id IS NULL) = (matched_subscription_id IS NULL)
      AND (matched_attempt_id IS NULL) = (matched_contract_id IS NULL)
      AND (matched_refund_id IS NULL OR matched_attempt_id IS NOT NULL)),
  CONSTRAINT ck_billing_remote_transactions_received CHECK (
    status <> 'RECEIVED' OR (matched_attempt_id IS NULL AND classified_at IS NULL)),
  CONSTRAINT ck_billing_remote_transactions_classified CHECK (status = 'RECEIVED' OR classified_at IS NOT NULL),
  CONSTRAINT ck_billing_remote_transactions_matched CHECK (status <> 'MATCHED' OR matched_attempt_id IS NOT NULL),
  CONSTRAINT ck_billing_remote_transactions_reason CHECK (status NOT IN ('QUARANTINED', 'PENDING_APPLY') OR reason IS NOT NULL),
  CONSTRAINT ck_billing_remote_transactions_applying CHECK (status <> 'APPLYING' OR lease_until IS NOT NULL),
  CONSTRAINT ck_billing_remote_transactions_applied CHECK (
    status <> 'APPLIED' OR (applied_at IS NOT NULL AND apply_code IS NOT NULL AND matched_attempt_id IS NOT NULL)),
  CONSTRAINT ck_billing_remote_transactions_claim CHECK (claim_generation >= 0)
);

CREATE INDEX ix_billing_remote_transactions_received ON billing_remote_transactions (id) WHERE status = 'RECEIVED';
CREATE INDEX ix_billing_remote_transactions_attempt
  ON billing_remote_transactions (matched_attempt_id) WHERE matched_attempt_id IS NOT NULL;
CREATE INDEX ix_billing_remote_transactions_apply_due
  ON billing_remote_transactions (next_apply_at, id) WHERE status = 'PENDING_APPLY';
CREATE INDEX ix_billing_remote_transactions_apply_lease
  ON billing_remote_transactions (lease_until, id) WHERE status = 'APPLYING';
CREATE INDEX ix_billing_remote_transactions_quarantined ON billing_remote_transactions (id) WHERE status = 'QUARANTINED';

CREATE TABLE billing_transaction_collection_days
(
  provider     VARCHAR(20)  NOT NULL,
  mode         VARCHAR(10)  NOT NULL,
  merchant_id  VARCHAR(100) NOT NULL,
  day          DATE         NOT NULL,
  read_at      TIMESTAMPTZ,
  created_at   TIMESTAMPTZ  NOT NULL,
  CONSTRAINT pk_billing_transaction_collection_days PRIMARY KEY (provider, mode, merchant_id, day)
);

CREATE TABLE billing_operator_actions
(
  id                 VARCHAR(13)  NOT NULL,
  operator_user_id   VARCHAR(13)  NOT NULL,
  action             VARCHAR(30)  NOT NULL,
  target_kind        VARCHAR(30)  NOT NULL,
  target_id          VARCHAR(13)  NOT NULL,
  workspace_id       VARCHAR(13),
  subscription_id    VARCHAR(13),
  reason             VARCHAR(500) NOT NULL,
  pg_transaction_key TEXT,
  request_key        VARCHAR(100) NOT NULL,
  created_at         TIMESTAMPTZ  NOT NULL,
  CONSTRAINT pk_billing_operator_actions PRIMARY KEY (id),
  CONSTRAINT uq_billing_operator_actions_request UNIQUE (operator_user_id, request_key),
  CONSTRAINT ck_billing_operator_actions_action CHECK (action IN (
    'ATTEMPT_APPROVED', 'ATTEMPT_NOT_APPROVED', 'REFUND_COMPLETED', 'REFUND_NOT_COMPLETED', 'ACKNOWLEDGE', 'REQUEST_REFUND')),
  CONSTRAINT ck_billing_operator_actions_target CHECK (target_kind IN (
    'ATTEMPT', 'REFUND', 'REMOTE_TRANSACTION', 'KEY_DELETION')),
  CONSTRAINT ck_billing_operator_actions_reason CHECK (char_length(reason) >= 1)
);

CREATE INDEX ix_billing_operator_actions_target ON billing_operator_actions (target_kind, target_id);

ALTER TABLE feedbacks DROP CONSTRAINT ck_feedbacks_kind;
ALTER TABLE feedbacks ADD CONSTRAINT ck_feedbacks_kind CHECK (kind IN ('INCIDENT', 'QUESTION', 'SUGGESTION', 'OTHER', 'BILLING'));
