-- 결제 첫 구매 표 8개(PRO-75, APP-1556). 모두 새 표라 기존 행을 건드리지 않는다. 되돌릴 때는 아래 표를 FK 역순으로 지우면 된다
-- (grants → attempts → setups → methods·commands → cycles·subscriptions 의 순환 FK 를 먼저 DROP CONSTRAINT → contracts → subscriptions).
--
-- workspace·user 로의 FK 는 두지 않는다. 공간 삭제(`WorkspaceDeletionStore.purge`)와 탈퇴의 CASCADE 가 금전 기록을 지우면 안 되고,
-- `workspace_id`·사용자 id 는 최소 보존용 논리 참조다. billing 안의 FK 는 모두 ON DELETE RESTRICT 다.
-- 「같은 root·같은 계약」은 복합 FK 로 강제한다 — 부모 쪽에 (id, subscription_id[, contract_id]) UNIQUE 를 두고 자식이 그 조합을 참조한다.
-- 상태는 문자열 + CHECK 다. 값은 core `billing/domain/BillingStatuses.kt` 와 같다.
-- 환불·webhook inbox·거래 staging·사용량 표는 이후 단계에서 만든다.
-- 토스·페이플 시절의 고객 키(provider_customer_key, 등록·수단·시도)와 읽지 않던 암호화 키 버전(encryption_key_version)은 만들지 않는다
-- (APP-1582 에서 이 파일에서 지웠다 — 어느 공유 DB 에도 적용된 적이 없다). 나이스페이 요청에 고객 키가 실리지 않고, 복호화가 버전을 보지 않으며
-- 키 회전이 없다. 키를 돌리게 되면 그때 버전 열과 복호화 분기를 함께 만든다.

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
      OR (billing_anchor_day BETWEEN 1 AND 31 AND billing_anchor_local_time IS NOT NULL AND billing_zone IS NOT NULL)),
  CONSTRAINT ck_billing_subscriptions_period CHECK (
    (current_period_start IS NULL AND current_period_end IS NULL) OR current_period_start < current_period_end)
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
  -- 자식의 같은-root 참조 대상
  CONSTRAINT uq_billing_contracts_root UNIQUE (id, subscription_id),
  -- scope 를 함께 저장한 자식(수단·승인 시도)의 같은-계약·같은-scope 참조 대상
  CONSTRAINT uq_billing_contracts_scope UNIQUE (id, subscription_id, provider, mode, merchant_id),
  CONSTRAINT ck_billing_contracts_provider CHECK (provider IN ('FAKE', 'NICEPAY')),
  -- root 가 지금 쓰는 계약은 billing_subscriptions.active_contract_id 하나다. 새 구매에서 어댑터의 상점·모드가 바뀌면 새 계약이 붙어
  -- root 에 계약이 여럿 남는다(D04 8번). 상점이 같은 root 가 여럿일 수 있어 merchant_id 자체는 유일하지 않다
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
    (scheduled_period_start IS NULL AND scheduled_period_end IS NULL) OR scheduled_period_start < scheduled_period_end),
  CONSTRAINT ck_billing_cycles_renewal CHECK (kind <> 'RENEWAL' OR scheduled_period_start IS NOT NULL),
  CONSTRAINT ck_billing_cycles_period CHECK (
    (period_start IS NULL AND period_end IS NULL) OR period_start < period_end),
  CONSTRAINT ck_billing_cycles_settled CHECK (status NOT IN ('PAID', 'REFUNDED') OR period_start IS NOT NULL)
);

-- root 당 OPEN 하나. 첫 구매는 요청 시각으로 식별하지 않고 root 잠금 아래 기존 OPEN 을 재사용한다
CREATE UNIQUE INDEX uq_billing_cycles_open ON billing_cycles (subscription_id) WHERE status = 'OPEN';
CREATE UNIQUE INDEX uq_billing_cycles_renewal_period
  ON billing_cycles (subscription_id, scheduled_period_start) WHERE kind = 'RENEWAL';

-- root ↔ cycle·contract 순환 참조는 두 표를 만든 뒤 잇는다. 처음 연결은 root INSERT → contract INSERT → root UPDATE 순서의 한 TX 다
ALTER TABLE billing_subscriptions
  ADD CONSTRAINT fk_billing_subscriptions_active_contract FOREIGN KEY (active_contract_id, id)
    REFERENCES billing_contracts (id, subscription_id) ON DELETE RESTRICT,
  ADD CONSTRAINT fk_billing_subscriptions_paid_cycle FOREIGN KEY (current_paid_cycle_id, id)
    REFERENCES billing_cycles (id, subscription_id) ON DELETE RESTRICT;

CREATE TABLE billing_payment_methods
(
  id                      VARCHAR(13)  NOT NULL,
  subscription_id         VARCHAR(13)  NOT NULL,
  contract_id             VARCHAR(13)  NOT NULL,
  provider                VARCHAR(20)  NOT NULL,
  mode                    VARCHAR(10)  NOT NULL,
  merchant_id             VARCHAR(100) NOT NULL,
  payer_user_id           VARCHAR(13)  NOT NULL,
  method_version          BIGINT       NOT NULL,
  -- 빌링키 원문은 저장하지 않는다. 암호문만 둔다. 키 폐기 뒤에는 암호문이 NULL 이다. 수단마다 자기 빌키다(발급할 때마다 새 키)
  billing_key_ciphertext  BYTEA,
  status                  VARCHAR(20)  NOT NULL,
  consent_version         VARCHAR(40)  NOT NULL,
  consented_at            TIMESTAMPTZ  NOT NULL,
  masked_card_snapshot    JSONB,
  created_at              TIMESTAMPTZ  NOT NULL,
  updated_at              TIMESTAMPTZ  NOT NULL,
  CONSTRAINT pk_billing_payment_methods PRIMARY KEY (id),
  CONSTRAINT fk_billing_payment_methods_contract FOREIGN KEY (contract_id, subscription_id, provider, mode, merchant_id)
    REFERENCES billing_contracts (id, subscription_id, provider, mode, merchant_id) ON DELETE RESTRICT,
  CONSTRAINT uq_billing_payment_methods_contract UNIQUE (id, subscription_id, contract_id),
  CONSTRAINT uq_billing_payment_methods_version UNIQUE (subscription_id, method_version),
  CONSTRAINT ck_billing_payment_methods_status CHECK (status IN ('CANDIDATE', 'ACTIVE', 'RETIRED', 'REVOKED')),
  CONSTRAINT ck_billing_payment_methods_key CHECK (status <> 'ACTIVE' OR billing_key_ciphertext IS NOT NULL),
  CONSTRAINT ck_billing_payment_methods_version CHECK (method_version >= 1)
);

CREATE UNIQUE INDEX uq_billing_payment_methods_active
  ON billing_payment_methods (subscription_id) WHERE status = 'ACTIVE';

CREATE TABLE billing_setups
(
  id                         VARCHAR(13) NOT NULL,
  subscription_id            VARCHAR(13) NOT NULL,
  contract_id                VARCHAR(13) NOT NULL,
  actor_user_id              VARCHAR(13) NOT NULL,
  purpose                    VARCHAR(20) NOT NULL,
  purchase_cycle_id          VARCHAR(13),
  status                     VARCHAR(30) NOT NULL,
  -- 카드 정보(번호·유효기간·생년월일·비밀번호)를 담는 열은 없다. 카드 제출 요청이 메모리에서만 쓰고 버린다(APP-1600)
  expires_at                 TIMESTAMPTZ NOT NULL,
  issued_method_id           VARCHAR(13),
  issued_at                  TIMESTAMPTZ,
  charge_generation_snapshot BIGINT      NOT NULL,
  product_version            VARCHAR(40) NOT NULL,
  agreement_version          VARCHAR(40) NOT NULL,
  amount_krw                 BIGINT      NOT NULL,
  agreement_snapshot         JSONB       NOT NULL,
  test_payment_notice        VARCHAR(40),
  -- 카드 제출이 발급을 선점한 동안의 리스. 지나도 결과가 없으면 복구 tick 이 ISSUE_UNKNOWN 으로 닫는다
  lease_until                TIMESTAMPTZ,
  created_at                 TIMESTAMPTZ NOT NULL,
  updated_at                 TIMESTAMPTZ NOT NULL,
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

-- root 당 진행 중 등록 하나. ISSUING 은 TTL 이 아니라 리스로 닫는다
CREATE UNIQUE INDEX uq_billing_setups_in_progress
  ON billing_setups (subscription_id) WHERE status IN ('CREATED', 'ISSUING');
-- 복구 tick: 리스가 지난 발급 중 등록
CREATE INDEX ix_billing_setups_lease ON billing_setups (lease_until, id) WHERE status = 'ISSUING';
-- 만료 sweep: 시작 전 등록만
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
  -- 토스 어댑터의 200자 제한을 전역 PG 제약으로 복사하지 않는다
  payment_key                TEXT,
  -- PG 가 알려 준 승인 시각. 취소·취소 조회가 주문번호와 이 시각(원거래 결제일자)으로 원 거래를 찾는다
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
  -- PG 의 매출전표 주소(APP-1600). 어댑터가 https 이고 200자 이하인 것만 넘긴다
  receipt_url                VARCHAR(200),
  created_at                 TIMESTAMPTZ  NOT NULL,
  updated_at                 TIMESTAMPTZ  NOT NULL,
  CONSTRAINT pk_billing_payment_attempts PRIMARY KEY (id),
  -- 같은 root 라도 다른 계약의 cycle·수단을 참조하지 못하게 (id, root, contract) 로 잇는다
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
-- cycle 당 효과 슬롯 하나. 환불 뒤에도 원 시도는 SUCCEEDED 로 남아 같은 cycle 을 다시 청구하지 못한다.
-- 확정 실패를 저장하고 새 시도를 넣을 때는 UPDATE 를 먼저 flush 해야 이 인덱스와 Hibernate 의 INSERT 우선 순서가 부딪치지 않는다
CREATE UNIQUE INDEX uq_billing_payment_attempts_effect_slot
  ON billing_payment_attempts (cycle_id) WHERE status IN ('PENDING', 'PROCESSING', 'UNKNOWN', 'SUCCEEDED');
-- 실행 tick(PENDING)과 복구 tick(UNKNOWN 은 예정 시각, PROCESSING 은 리스 만료)
CREATE INDEX ix_billing_payment_attempts_due
  ON billing_payment_attempts (next_attempt_at, id) WHERE status IN ('PENDING', 'UNKNOWN');
CREATE INDEX ix_billing_payment_attempts_lease
  ON billing_payment_attempts (lease_until, id) WHERE status = 'PROCESSING';
-- 신규 구매·갱신 가드: root 의 미정산·수동 확인 건
CREATE INDEX ix_billing_payment_attempts_unsettled
  ON billing_payment_attempts (subscription_id)
  WHERE status IN ('PENDING', 'PROCESSING', 'UNKNOWN') OR requires_manual_review;

CREATE TABLE billing_commands
(
  id                  VARCHAR(13)  NOT NULL,
  subscription_id     VARCHAR(13)  NOT NULL,
  actor_user_id       VARCHAR(13)  NOT NULL,
  -- 명령이 늘 때마다 마이그레이션을 만들지 않으려고 CHECK 를 두지 않는다(값은 BillingOperation)
  operation           VARCHAR(40)  NOT NULL,
  request_key         VARCHAR(100) NOT NULL,
  request_fingerprint BYTEA        NOT NULL,
  -- 명령 TX 가 결과와 함께 한 번에 남긴다. 재생은 이 id 로 현재 상태를 다시 읽는다(응답 본문을 저장하지 않는다)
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
  recording_allowance_ms    BIGINT       NOT NULL,
  policy_version            VARCHAR(40)  NOT NULL,
  created_at                TIMESTAMPTZ  NOT NULL,
  updated_at                TIMESTAMPTZ  NOT NULL,
  CONSTRAINT pk_billing_entitlement_grants PRIMARY KEY (id),
  CONSTRAINT fk_billing_entitlement_grants_subscription FOREIGN KEY (subscription_id)
    REFERENCES billing_subscriptions (id) ON DELETE RESTRICT,
  -- PAID 는 같은 root 의 원 승인만 근거로 삼는다
  CONSTRAINT fk_billing_entitlement_grants_attempt FOREIGN KEY (source_payment_attempt_id, subscription_id)
    REFERENCES billing_payment_attempts (id, subscription_id) ON DELETE RESTRICT,
  -- Free 월 지급·fixture 재실행을 한 번으로 막는다
  CONSTRAINT uq_billing_entitlement_grants_source UNIQUE (subscription_id, source_kind, source_key),
  CONSTRAINT ck_billing_entitlement_grants_kind CHECK (source_kind IN ('FREE', 'PAID')),
  CONSTRAINT ck_billing_entitlement_grants_status CHECK (status IN ('ACTIVE', 'REVOKED')),
  CONSTRAINT ck_billing_entitlement_grants_revoked CHECK ((status = 'REVOKED') = (revoked_at IS NOT NULL)),
  CONSTRAINT ck_billing_entitlement_grants_range CHECK (starts_at < ends_at),
  CONSTRAINT ck_billing_entitlement_grants_paid CHECK (
    source_kind <> 'PAID' OR (source_payment_attempt_id IS NOT NULL AND ends_at IS NOT NULL AND recording_allowance_ms > 0)),
  CONSTRAINT ck_billing_entitlement_grants_allowance CHECK (recording_allowance_ms >= 0)
);

-- 승인 한 건에 PAID 지급 하나
CREATE UNIQUE INDEX uq_billing_entitlement_grants_attempt
  ON billing_entitlement_grants (source_payment_attempt_id) WHERE source_payment_attempt_id IS NOT NULL;
-- 현재 유효 지급 조회. 만료는 UPDATE 하지 않고 조회가 [starts_at, ends_at) 로 거른다
CREATE INDEX ix_billing_entitlement_grants_active
  ON billing_entitlement_grants (subscription_id, starts_at) WHERE status = 'ACTIVE';
