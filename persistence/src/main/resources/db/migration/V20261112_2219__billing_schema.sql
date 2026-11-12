-- 결제 표 전부(PRO-75). 배포 전에 이 브랜치의 결제 마이그레이션 16개(V20261111_1536 ~ V20261112_0716)를 최종 상태 하나로 합쳤다(APP-1582).
-- 앞 파일의 CHECK 를 뒤 파일이 갈아 끼우던 것은 최종 식만 남겼고, 뒤에 ADD COLUMN 으로 붙던 열은 표 끝에 그대로 둔다(열 순서가 합치기 전과 같다).
-- 합친 파일들은 어느 공유 DB 에도 적용된 적이 없다. 로컬·하네스 DB 에 옛 번호가 남아 있으면 「적용된 버전이 사라졌다」로 기동이 실패하니 DB 를 새로 만든다.
--
-- 모두 새 표라 기존 행을 건드리지 않는다. 기존 표는 feedbacks 의 종류 CHECK 하나만 갈아 끼운다(맨 끝). 되돌릴 때는 아래 표를 FK 역순으로 지우면 된다
-- (operator_actions·collection_days → remote_transactions → refunds → usage_sessions → usage_periods → grants → attempts → setups → methods·commands
-- → cycles·subscriptions 의 순환 FK 를 먼저 DROP CONSTRAINT → contracts → subscriptions). 이 표들이 지워져도 다른 도메인 표는 참조하지 않는다.
--
-- workspace·user 로의 FK 는 두지 않는다. 공간 삭제(`WorkspaceDeletionStore.purge`)와 탈퇴의 CASCADE 가 금전 기록을 지우면 안 되고,
-- `workspace_id`·사용자 id 는 최소 보존용 논리 참조다. billing 안의 FK 는 모두 ON DELETE RESTRICT 다.
-- 「같은 root·같은 계약」은 복합 FK 로 강제한다 — 부모 쪽에 (id, subscription_id[, contract_id]) UNIQUE 를 두고 자식이 그 조합을 참조한다.
-- 상태는 문자열 + CHECK 다. 값은 core `billing/domain/BillingStatuses.kt`·`TransactionCollection.kt` 와 같다.
-- 「짝」 CHECK(둘이 함께 NULL 이거나 함께 있고 순서가 맞다)는 두 값이 함께 있음을 명시한 뒤 비교한다 — `(a IS NULL AND b IS NULL) OR a < b` 는
-- 한쪽만 NULL 이면 비교가 UNKNOWN 이라 CHECK 를 통과한다(codex 리뷰 1회차 5번).
-- 토스·페이플 시절의 고객 키(provider_customer_key)와 읽지 않던 암호화 키 버전(encryption_key_version)은 만들지 않는다. 나이스페이 요청에
-- 고객 키가 실리지 않고, 복호화가 버전을 보지 않으며 키 회전이 없다. 키를 돌리게 되면 그때 버전 열과 복호화 분기를 함께 만든다.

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
  -- 자식의 같은-root 참조 대상
  CONSTRAINT uq_billing_contracts_root UNIQUE (id, subscription_id),
  -- scope 를 함께 저장한 자식(수단·승인 시도·환불·원격 거래)의 같은-계약·같은-scope 참조 대상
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
    (scheduled_period_start IS NULL AND scheduled_period_end IS NULL)
      OR (scheduled_period_start IS NOT NULL AND scheduled_period_end IS NOT NULL
          AND scheduled_period_start < scheduled_period_end)),
  CONSTRAINT ck_billing_cycles_renewal CHECK (kind <> 'RENEWAL' OR scheduled_period_start IS NOT NULL),
  CONSTRAINT ck_billing_cycles_period CHECK (
    (period_start IS NULL AND period_end IS NULL)
      OR (period_start IS NOT NULL AND period_end IS NOT NULL AND period_start < period_end)),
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
  id                         VARCHAR(13)  NOT NULL,
  subscription_id            VARCHAR(13)  NOT NULL,
  contract_id                VARCHAR(13)  NOT NULL,
  provider                   VARCHAR(20)  NOT NULL,
  mode                       VARCHAR(10)  NOT NULL,
  merchant_id                VARCHAR(100) NOT NULL,
  payer_user_id              VARCHAR(13)  NOT NULL,
  method_version             BIGINT       NOT NULL,
  -- 빌링키 원문은 저장하지 않는다. 암호문만 둔다. 키 폐기 뒤에는 암호문이 NULL 이다. 수단마다 자기 빌키다(발급할 때마다 새 키)
  billing_key_ciphertext     BYTEA,
  status                     VARCHAR(20)  NOT NULL,
  consent_version            VARCHAR(40)  NOT NULL,
  consented_at               TIMESTAMPTZ  NOT NULL,
  masked_card_snapshot       JSONB,
  created_at                 TIMESTAMPTZ  NOT NULL,
  updated_at                 TIMESTAMPTZ  NOT NULL,
  -- 빌링키 삭제(APP-1559)는 「의도 기록(key_deletion_requested_at) → PG 삭제(TX 밖) → 암호문 NULL」이고 거래 기록(승인·환불 행)은 지우지 않는다
  key_deletion_requested_at  TIMESTAMPTZ,
  key_deletion_next_at       TIMESTAMPTZ,
  key_deletion_attempts      INTEGER      NOT NULL DEFAULT 0,
  -- 재시도 한도까지 보내고도 결과를 모르면 세우고 삭제 worker 후보에서 뺀다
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
-- 삭제 worker: 의도가 있고 아직 암호문이 남은 것만
CREATE INDEX ix_billing_payment_methods_key_deletion
  ON billing_payment_methods (key_deletion_next_at, id) WHERE key_deletion_requested_at IS NOT NULL AND billing_key_ciphertext IS NOT NULL;
-- 내 결제 내역(APP-1559)이 결제자로 수단을 찾는다
CREATE INDEX ix_billing_payment_methods_payer ON billing_payment_methods (payer_user_id);
-- 결제 이상 감시(APP-1575)가 복구 tick(30초)마다 세는 수동 확인 대기. 평소 0건이라 인덱스도 비어 있다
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
  -- 카드 등록 실패·발급 거절의 정제된 코드. PG 원문 메시지는 두지 않는다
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

-- 권한 지급. FREE(월 지급, 양수 제공량)·PAID(원 승인 근거)·RENEWAL_PENDING(결과 대기 지급, APP-1559)이다.
-- 녹음 제공량 NULL 은 「무제한」이고 PAID·RENEWAL_PENDING 만 허용한다 — 유료 구독은 녹음 무제한이다(PRO-75 제품 결정, APP-1562).
-- RENEWAL_PENDING 은 갱신을 열 때 예정 기간으로 남기는 무제한 권한이고 그 갱신 cycle 이 OPEN 인 동안(승인 결과를 기다리는 동안)만 유효하다
-- (2026-11-11, 거절 뒤 유예는 없앴다). 근거는 승인이 아니라 갱신 cycle(source_key `RENEWAL_PENDING:{cycleId}`)이라 원 승인이 없다.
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
  -- PAID 는 같은 root 의 원 승인만 근거로 삼는다
  CONSTRAINT fk_billing_entitlement_grants_attempt FOREIGN KEY (source_payment_attempt_id, subscription_id)
    REFERENCES billing_payment_attempts (id, subscription_id) ON DELETE RESTRICT,
  -- Free 월 지급·fixture 재실행을 한 번으로 막는다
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

-- 승인 한 건에 PAID 지급 하나
CREATE UNIQUE INDEX uq_billing_entitlement_grants_attempt
  ON billing_entitlement_grants (source_payment_attempt_id) WHERE source_payment_attempt_id IS NOT NULL;
-- 현재 유효 지급 조회. 만료는 UPDATE 하지 않고 조회가 [starts_at, ends_at) 로 거른다
CREATE INDEX ix_billing_entitlement_grants_active
  ON billing_entitlement_grants (subscription_id, starts_at) WHERE status = 'ACTIVE';

-- 녹음 사용량(APP-1562). 단위는 16kHz 샘플 수(BIGINT)다. 정본은 봉인 때 `transcription_sessions.audio_samples` 이고 분 올림을 하지 않는다.
-- 기간은 권한(grant) 하나다 — 유효한 PAID 가 있으면 그것, 없으면 그 달(Asia/Seoul)의 FREE.
-- 유료(PAID)는 녹음 무제한이다. 그 기간은 allowance_samples 가 NULL 이고 used 는 표시용으로만 센다.
-- 한도 검사는 FREE 기간의 「시작」에만 건다(봉인된 used ≥ allowance 면 거절) — 진행 중인 회의는 끝까지 녹음하고 실제 길이를 센다.
-- 예약(진행 중 녹음에 미리 잡는 수량)은 두지 않는다. 한도 직전에 동시에 시작한 녹음은 모두 통과하고 끝난 뒤 각자의 길이가 더해진다.
CREATE TABLE billing_usage_periods
(
  id                VARCHAR(13) NOT NULL,
  subscription_id   VARCHAR(13) NOT NULL,
  grant_id          VARCHAR(13) NOT NULL,
  -- NULL = 무제한(PAID)
  allowance_samples BIGINT,
  -- 봉인된 실제 길이의 합. 진행 중 회의는 끝까지 녹음하므로 allowance 를 넘을 수 있고, 그것을 사실로 남긴다
  used_samples      BIGINT      NOT NULL,
  created_at        TIMESTAMPTZ NOT NULL,
  updated_at        TIMESTAMPTZ NOT NULL,
  CONSTRAINT pk_billing_usage_periods PRIMARY KEY (id),
  CONSTRAINT fk_billing_usage_periods_subscription FOREIGN KEY (subscription_id)
    REFERENCES billing_subscriptions (id) ON DELETE RESTRICT,
  CONSTRAINT fk_billing_usage_periods_grant FOREIGN KEY (grant_id)
    REFERENCES billing_entitlement_grants (id) ON DELETE RESTRICT,
  -- 첫 시작이 지연 생성한다. 동시에 둘이 만들어도 하나다(ON CONFLICT DO NOTHING)
  CONSTRAINT uq_billing_usage_periods_grant UNIQUE (grant_id),
  CONSTRAINT ck_billing_usage_periods_values CHECK (
    (allowance_samples IS NULL OR allowance_samples >= 0) AND used_samples >= 0)
);

-- 세션당 한 행. 그 세션이 이미 센 길이(절댓값)를 남겨 재봉인·재부착 뒤 정산이 차분만 더한다. session_id 는 전사 세션 id 인데 FK 를 두지 않는다 —
-- 노트 삭제의 CASCADE 가 세션을 지워도 사용 기록은 남아야 한다(사용량을 돌려주지 않는다).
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

-- 환불(APP-1557). 승인 한 건(payment_attempt_id)에 효과 슬롯(PENDING/PROCESSING/UNKNOWN/SUCCEEDED) 하나다 — origin(OPERATOR/RECONCILIATION/
-- COMPENSATION)을 합쳐서다. 원 승인과 같은 root·같은 계약·같은 scope 는 복합 FK 로 강제한다. 상태 값은 core `billing/domain/BillingStatuses.kt` 의
-- RefundStatus·RefundOrigin 과 같다. 금액·대상 검사(전액 취소인가, 원 승인이 SUCCEEDED 인가)는 결과 TX 의 서비스 잠금이 맡는다.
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
  -- 운영자·보상 환불 행에 있다(상점 화면 취소를 조회로 확인한 RECONCILIATION 은 NULL). 취소 요청에는 싣지 않는다 — PG 에 멱등키가 없다
  idempotency_key          VARCHAR(300),
  -- 토스 transactionKey 처럼 PG 가 준 취소 거래 키
  remote_transaction_key   TEXT,
  -- PG 로 보내는 정제된 사유 코드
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
  -- 운영자 환불의 사유(2026-11-11 결정 「환불은 문의로만」). 문의를 받은 운영자가 적은 자유 글이고 PG 로 보내지 않는다.
  -- 누가 실행했는지는 requested_by_user_id 다. 다른 출처(보상·대사)는 NULL 이다
  reason_note              VARCHAR(500),
  CONSTRAINT pk_billing_refunds PRIMARY KEY (id),
  -- 원 승인과 같은 root·같은 계약
  CONSTRAINT fk_billing_refunds_attempt FOREIGN KEY (payment_attempt_id, subscription_id, contract_id)
    REFERENCES billing_payment_attempts (id, subscription_id, contract_id) ON DELETE RESTRICT,
  -- 원 계약의 scope 로만 취소한다
  CONSTRAINT fk_billing_refunds_contract FOREIGN KEY (contract_id, subscription_id, provider, mode, merchant_id)
    REFERENCES billing_contracts (id, subscription_id, provider, mode, merchant_id) ON DELETE RESTRICT,
  CONSTRAINT ck_billing_refunds_status CHECK (status IN ('PENDING', 'PROCESSING', 'UNKNOWN', 'SUCCEEDED', 'FAILED')),
  CONSTRAINT ck_billing_refunds_origin CHECK (origin IN ('OPERATOR', 'RECONCILIATION', 'COMPENSATION')),
  CONSTRAINT ck_billing_refunds_values CHECK (amount_krw > 0 AND claim_generation >= 0),
  -- OPERATOR(운영자 환불)는 요청자(운영자)·멱등키가 있다. COMPENSATION 은 시스템 명령이라 요청자가 없고 멱등키가 있다.
  -- RECONCILIATION 은 외부 취소를 조회로 확인한 조정 기록이라 처음부터 원 취소 키가 있는 SUCCEEDED 다(취소 API 를 부르지 않는다)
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

-- 승인 한 건에 환불 효과 하나(origin 합산). FAILED 만 슬롯을 비운다
CREATE UNIQUE INDEX uq_billing_refunds_effect_slot
  ON billing_refunds (payment_attempt_id) WHERE status IN ('PENDING', 'PROCESSING', 'UNKNOWN', 'SUCCEEDED');
-- 같은 상점의 원 취소 거래는 한 행에만 연결한다
CREATE UNIQUE INDEX uq_billing_refunds_remote_transaction
  ON billing_refunds (provider, mode, merchant_id, remote_transaction_key) WHERE remote_transaction_key IS NOT NULL;
CREATE UNIQUE INDEX uq_billing_refunds_idempotency_key
  ON billing_refunds (provider, mode, merchant_id, idempotency_key) WHERE idempotency_key IS NOT NULL;
-- 실행 tick(PENDING)과 복구 tick(UNKNOWN 은 예정 시각, PROCESSING 은 리스 만료)
CREATE INDEX ix_billing_refunds_due ON billing_refunds (next_attempt_at, id) WHERE status IN ('PENDING', 'UNKNOWN');
CREATE INDEX ix_billing_refunds_lease ON billing_refunds (lease_until, id) WHERE status = 'PROCESSING';
-- 새 구매·갱신 가드: root 의 미정산·수동 확인 환불
CREATE INDEX ix_billing_refunds_unsettled
  ON billing_refunds (subscription_id)
  WHERE status IN ('PENDING', 'PROCESSING', 'UNKNOWN') OR requires_manual_review;

-- 거래 대사(APP-1561). staging 행 하나 = PG 거래 기록 하나이고 상점 안 원격 거래 키로 유일하다. 수집은 하루 한 번 닫힌 날(KST)을 하루씩
-- 통째로 읽어 이 표에 upsert 할 뿐 이어 읽기 상태(scan·cursor)를 두지 않는다. status 는 「우리 기록과 맞대 본 분류」와 적용의 진행이다.
-- 적용 흐름: claim TX(PENDING_APPLY → APPLYING, claim_generation+1, lease_until) → PG 단건 조회(TX 밖) → 결과 TX(claim_generation 이
-- 그대로일 때만 APPLIED·QUARANTINED, 다시 볼 것은 PENDING_APPLY + next_apply_at). claim_generation 이 조회 횟수이고 한도는 설정이 정한다.
CREATE TABLE billing_remote_transactions
(
  id                       VARCHAR(13)  NOT NULL,
  provider                 VARCHAR(20)  NOT NULL,
  mode                     VARCHAR(10)  NOT NULL,
  merchant_id              VARCHAR(100) NOT NULL,
  -- 토스·fake 는 transactionKey. 같은 결제의 승인·취소는 이 키로 갈린다
  remote_record_key        TEXT         NOT NULL,
  payment_key              TEXT,
  order_id                 VARCHAR(64),
  -- PG 가 준 거래 상태 원문(DONE·CANCELED·PARTIAL_CANCELED 등). 분류는 status 열이 한다
  remote_status            VARCHAR(40)  NOT NULL,
  occurred_at              TIMESTAMPTZ  NOT NULL,
  amount                   BIGINT       NOT NULL,
  currency                 VARCHAR(3)   NOT NULL,
  -- 금융 내용(결제 키·주문·상태·금액·통화·시각)의 SHA-256(hex). 같은 키가 다른 지문으로 오면 덮지 않는다
  financial_fingerprint    VARCHAR(64)  NOT NULL,
  -- 같은 키로 다른 지문이 왔을 때 그 지문. 원 행의 사실은 그대로 두고 분류가 격리한다
  conflicting_fingerprint  VARCHAR(64),
  -- 금융 사실에 필요한 필드만 정제해 둔 것(카드·고객 키·영수증 주소는 싣지 않는다)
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
  -- 적용 대기(PENDING_APPLY)의 next_apply_at NULL 은 「지금 집어도 된다」
  claim_generation         BIGINT       NOT NULL DEFAULT 0,
  lease_until              TIMESTAMPTZ,
  next_apply_at            TIMESTAMPTZ,
  -- 적용의 종결 까닭: APPLIED 면 EFFECT_APPLIED·ALREADY_SETTLED, 적용이 격리했으면 LOOKUP_MISMATCH·LOOKUP_EXHAUSTED·APPLY_CONTRADICTION.
  -- reason(UNKNOWN_APPROVAL·UNKNOWN_CANCEL)은 분류의 까닭이라 따로 둔다
  apply_code               VARCHAR(40),
  applied_at               TIMESTAMPTZ,
  CONSTRAINT pk_billing_remote_transactions PRIMARY KEY (id),
  CONSTRAINT uq_billing_remote_transactions_key UNIQUE (provider, mode, merchant_id, remote_record_key),
  -- 연결한 시도는 그 root·계약의 시도이고, 그 계약은 이 거래와 같은 상점이다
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
  -- 연결 열은 셋이 함께 있거나 함께 없다. 아직 분류 전(RECEIVED)이면 없다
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

-- 분류 tick 이 집는 행
CREATE INDEX ix_billing_remote_transactions_received ON billing_remote_transactions (id) WHERE status = 'RECEIVED';
-- 연결한 시도 쪽에서 찾기(적용 절반이 쓴다)
CREATE INDEX ix_billing_remote_transactions_attempt
  ON billing_remote_transactions (matched_attempt_id) WHERE matched_attempt_id IS NOT NULL;
-- 적용 tick: 예정 시각이 된 PENDING_APPLY, 리스가 지난 APPLYING
CREATE INDEX ix_billing_remote_transactions_apply_due
  ON billing_remote_transactions (next_apply_at, id) WHERE status = 'PENDING_APPLY';
CREATE INDEX ix_billing_remote_transactions_apply_lease
  ON billing_remote_transactions (lease_until, id) WHERE status = 'APPLYING';
-- 결제 이상 감시(APP-1575)가 세는 수동 확인 대기
CREATE INDEX ix_billing_remote_transactions_quarantined ON billing_remote_transactions (id) WHERE status = 'QUARANTINED';

-- 날짜별 수집 결과(APP-1585). 이어 읽기용이 아니다 — 수집은 날마다 그날을 처음부터 다시 읽는다. 한 번도 다 읽지 못한 채(read_at 이 NULL)
-- 읽는 창(어제부터 billing.collection.days 일) 밖으로 밀려난 날을 알아보려고만 둔다. 창 밖의 행은 수집이 지우며 그런 날을 ERROR 로 알린다.
CREATE TABLE billing_transaction_collection_days
(
  provider     VARCHAR(20)  NOT NULL,
  mode         VARCHAR(10)  NOT NULL,
  merchant_id  VARCHAR(100) NOT NULL,
  -- 거래 목록의 날짜(한국 날짜)
  day          DATE         NOT NULL,
  -- 그날을 처음 끝까지 읽은 시각. NULL 이면 아직 다 읽지 못했다
  read_at      TIMESTAMPTZ,
  created_at   TIMESTAMPTZ  NOT NULL,
  CONSTRAINT pk_billing_transaction_collection_days PRIMARY KEY (provider, mode, merchant_id, day)
);

-- 결제 운영 명령의 감사 기록(APP-1576). 수동 확인을 끝내는 확정 명령·「확인함」·운영자 환불이 한 줄씩 남긴다. 추가만 한다(코드에 고치거나 지우는
-- 경로가 없다). 상태를 바꾸는 명령은 같은 TX 에서 쓰므로 이 줄이 없으면 그 변경도 없다. 「확인함」은 이 줄이 곧 확인 표시다(다른 표에 열을 더하지 않는다).
-- (operator_user_id, request_key) 유일 — 같은 요청을 두 번 보내면 같은 줄을 돌려준다. 공간·사용자 FK 는 다른 billing 표처럼 두지 않는다(논리 참조).
-- 되돌리면 감사 기록과 확인 표시가 함께 사라진다.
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

-- 「확인함」으로 목록·감시 건수에서 빼는 NOT EXISTS 와 대상별 감사 조회
CREATE INDEX ix_billing_operator_actions_target ON billing_operator_actions (target_kind, target_id);

-- 문의 종류에 결제·환불(BILLING)을 더한다(2026-11-11 「환불은 문의로만」). feedbacks 는 이미 배포된 표라 V20261018_1200 을 고치지 않고
-- CHECK 를 갈아 끼운다. 값을 덮지 않는다 — 기존 행은 넷 중 하나라 새 제약을 그대로 통과한다. 되돌리려면 BILLING 행이 없음을 확인한 뒤
-- 옛 목록으로 다시 갈아 끼운다.
ALTER TABLE feedbacks DROP CONSTRAINT ck_feedbacks_kind;
ALTER TABLE feedbacks ADD CONSTRAINT ck_feedbacks_kind CHECK (kind IN ('INCIDENT', 'QUESTION', 'SUGGESTION', 'OTHER', 'BILLING'));
