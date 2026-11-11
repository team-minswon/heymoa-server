-- 결제 환불 표(PRO-75, APP-1557). 새 표라 기존 행을 건드리지 않는다. 되돌릴 때는 이 표를 DROP 하면 된다(다른 표가 참조하지 않는다).
--
-- 승인 한 건(payment_attempt_id)에 효과 슬롯(PENDING/PROCESSING/UNKNOWN/SUCCEEDED) 하나다 — origin(USER/RECONCILIATION/COMPENSATION)을
-- 합쳐서다. 원 승인과 같은 root·같은 계약·같은 scope 는 복합 FK 로 강제한다. 상태 값은 core `billing/domain/BillingStatuses.kt` 의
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
  -- PG 별 계약이라 NULL 일 수 있다(상점 화면 취소를 조회로 확인한 RECONCILIATION)
  idempotency_key          VARCHAR(300),
  -- 토스 transactionKey 처럼 PG 가 준 취소 거래 키
  remote_transaction_key   TEXT,
  reason_code              VARCHAR(100) NOT NULL,
  requested_by_user_id     VARCHAR(13),
  first_dispatched_at      TIMESTAMPTZ,
  mutation_retry_deadline  TIMESTAMPTZ,
  request_contract_version VARCHAR(40)  NOT NULL,
  next_attempt_at          TIMESTAMPTZ,
  lease_until              TIMESTAMPTZ,
  claim_generation         BIGINT       NOT NULL,
  completed_at             TIMESTAMPTZ,
  requires_manual_review   BOOLEAN      NOT NULL,
  error_code               VARCHAR(100),
  created_at               TIMESTAMPTZ  NOT NULL,
  updated_at               TIMESTAMPTZ  NOT NULL,
  CONSTRAINT pk_billing_refunds PRIMARY KEY (id),
  -- 원 승인과 같은 root·같은 계약
  CONSTRAINT fk_billing_refunds_attempt FOREIGN KEY (payment_attempt_id, subscription_id, contract_id)
    REFERENCES billing_payment_attempts (id, subscription_id, contract_id) ON DELETE RESTRICT,
  -- 원 계약의 scope 로만 취소한다
  CONSTRAINT fk_billing_refunds_contract FOREIGN KEY (contract_id, subscription_id, provider, mode, merchant_id)
    REFERENCES billing_contracts (id, subscription_id, provider, mode, merchant_id) ON DELETE RESTRICT,
  CONSTRAINT ck_billing_refunds_status CHECK (status IN ('PENDING', 'PROCESSING', 'UNKNOWN', 'SUCCEEDED', 'FAILED')),
  CONSTRAINT ck_billing_refunds_origin CHECK (origin IN ('USER', 'RECONCILIATION', 'COMPENSATION')),
  CONSTRAINT ck_billing_refunds_values CHECK (amount_krw > 0 AND claim_generation >= 0),
  -- USER 는 요청자·멱등키가 있다. COMPENSATION 은 시스템 명령이라 요청자가 없고 멱등키가 있다.
  -- RECONCILIATION 은 외부 취소를 조회로 확인한 조정 기록이라 처음부터 원 취소 키가 있는 SUCCEEDED 다(취소 API 를 부르지 않는다)
  CONSTRAINT ck_billing_refunds_user CHECK (
    origin <> 'USER' OR (requested_by_user_id IS NOT NULL AND idempotency_key IS NOT NULL)),
  CONSTRAINT ck_billing_refunds_compensation CHECK (
    origin <> 'COMPENSATION' OR (requested_by_user_id IS NULL AND idempotency_key IS NOT NULL)),
  CONSTRAINT ck_billing_refunds_reconciliation CHECK (
    origin <> 'RECONCILIATION' OR (status = 'SUCCEEDED' AND remote_transaction_key IS NOT NULL)),
  CONSTRAINT ck_billing_refunds_succeeded CHECK (
    status <> 'SUCCEEDED' OR (remote_transaction_key IS NOT NULL AND completed_at IS NOT NULL)),
  CONSTRAINT ck_billing_refunds_completed CHECK ((status IN ('SUCCEEDED', 'FAILED')) = (completed_at IS NOT NULL)),
  CONSTRAINT ck_billing_refunds_processing CHECK (status <> 'PROCESSING' OR lease_until IS NOT NULL),
  -- 재전송 기한은 첫 전송이 있어야만 있고 그보다 뒤다. 한쪽만 있는 값을 비교로 통과시키지 않게 존재를 먼저 적는다
  CONSTRAINT ck_billing_refunds_retry_deadline CHECK (
    mutation_retry_deadline IS NULL
      OR (first_dispatched_at IS NOT NULL AND mutation_retry_deadline > first_dispatched_at))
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
-- 새 구매·재결제 가드: root 의 미정산·수동 확인 환불
CREATE INDEX ix_billing_refunds_unsettled
  ON billing_refunds (subscription_id)
  WHERE status IN ('PENDING', 'PROCESSING', 'UNKNOWN') OR requires_manual_review;
