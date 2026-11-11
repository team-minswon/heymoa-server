-- 거래 대사의 수집 절반(PRO-75, APP-1561). 새 표 둘이라 기존 표·행을 잠그거나 고치지 않는다(billing_payment_attempts·billing_contracts·
-- billing_refunds 는 FK 의 참조 대상일 뿐이다). 되돌릴 때는 billing_remote_transactions → billing_transaction_scans 순서로 DROP 하면 된다
-- (다른 표가 이 둘을 참조하지 않는다).
--
-- scan 하나 = 한 상점(scope)의 고정 기간 한 번의 수집이다. scope·기간·조회 조건은 만든 뒤 바뀌지 않고, 같은 기간을 다시 훑을 때는 새 scan 을
-- cursor NULL 로 만든다(기간 UNIQUE 없음). staging 행 하나 = PG 거래 기록 하나이고 상점 안 원격 거래 키로 유일하다. 수집 완료와 금전 반영은
-- 다른 checkpoint 다 — 이 표의 status 는 「우리 기록과 맞대 본 분류」까지이고 금전 효과는 아직 적용하지 않는다.
-- 상태 값은 core `billing/domain/TransactionCollection.kt` 의 ScanStatus·RemoteTransactionStatus 와 같다.

CREATE TABLE billing_transaction_scans
(
  id                       VARCHAR(13)  NOT NULL,
  provider                 VARCHAR(20)  NOT NULL,
  mode                     VARCHAR(10)  NOT NULL,
  merchant_id              VARCHAR(100) NOT NULL,
  window_start             TIMESTAMPTZ  NOT NULL,
  window_end               TIMESTAMPTZ  NOT NULL,
  -- 실제로 PG 에 묻는 시작 시각. PG 가 조회를 허용하는 범위(토스 테스트 상점은 최근 3일)가 window_start 보다 늦으면 그 앞은 coverage gap 이다
  coverage_start           TIMESTAMPTZ  NOT NULL,
  page_limit               INTEGER      NOT NULL,
  request_contract_version VARCHAR(40)  NOT NULL,
  -- scope·coverage_start·window_end·page_limit·계약 버전의 SHA-256(hex). 페이지마다 다시 계산해 다르면 이 cursor 로 이어 가지 않는다
  query_fingerprint        VARCHAR(64)  NOT NULL,
  -- 다음 페이지의 startingAfter(마지막으로 저장한 거래 키)와 그 거래의 시각. 둘 다 없거나 둘 다 있다
  starting_after           TEXT,
  cursor_occurred_at       TIMESTAMPTZ,
  page_number              INTEGER      NOT NULL,
  fetched_count            BIGINT       NOT NULL,
  inserted_count           BIGINT       NOT NULL,
  status                   VARCHAR(20)  NOT NULL,
  claim_generation         BIGINT       NOT NULL,
  lease_until              TIMESTAMPTZ,
  next_attempt_at          TIMESTAMPTZ,
  error_code               VARCHAR(100),
  completed_at             TIMESTAMPTZ,
  created_at               TIMESTAMPTZ  NOT NULL,
  updated_at               TIMESTAMPTZ  NOT NULL,
  CONSTRAINT pk_billing_transaction_scans PRIMARY KEY (id),
  -- staging.first_scan 이 같은 scope 의 scan 만 가리키게 하는 복합 FK 대상
  CONSTRAINT uq_billing_transaction_scans_scope UNIQUE (id, provider, mode, merchant_id),
  CONSTRAINT ck_billing_transaction_scans_status CHECK (status IN ('PENDING', 'PROCESSING', 'COMPLETED', 'BLOCKED')),
  CONSTRAINT ck_billing_transaction_scans_window CHECK (
    window_start < window_end AND coverage_start >= window_start AND coverage_start <= window_end),
  CONSTRAINT ck_billing_transaction_scans_values CHECK (
    page_limit > 0 AND page_number >= 0 AND fetched_count >= 0 AND inserted_count >= 0 AND inserted_count <= fetched_count
      AND claim_generation >= 0 AND char_length(query_fingerprint) = 64),
  CONSTRAINT ck_billing_transaction_scans_cursor CHECK ((starting_after IS NULL) = (cursor_occurred_at IS NULL)),
  CONSTRAINT ck_billing_transaction_scans_pending CHECK (status <> 'PENDING' OR next_attempt_at IS NOT NULL),
  CONSTRAINT ck_billing_transaction_scans_processing CHECK (status <> 'PROCESSING' OR lease_until IS NOT NULL),
  CONSTRAINT ck_billing_transaction_scans_completed CHECK ((status = 'COMPLETED') = (completed_at IS NOT NULL)),
  CONSTRAINT ck_billing_transaction_scans_blocked CHECK (status <> 'BLOCKED' OR error_code IS NOT NULL)
);

-- 수집 tick: 예정 시각이 된 PENDING, 리스가 지난 PROCESSING
CREATE INDEX ix_billing_transaction_scans_due ON billing_transaction_scans (next_attempt_at, id) WHERE status = 'PENDING';
CREATE INDEX ix_billing_transaction_scans_lease ON billing_transaction_scans (lease_until, id) WHERE status = 'PROCESSING';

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
  first_scan_id            VARCHAR(13)  NOT NULL,
  status                   VARCHAR(20)  NOT NULL,
  reason                   VARCHAR(40),
  matched_attempt_id       VARCHAR(13),
  matched_subscription_id  VARCHAR(13),
  matched_contract_id      VARCHAR(13),
  matched_refund_id        VARCHAR(13),
  classified_at            TIMESTAMPTZ,
  created_at               TIMESTAMPTZ  NOT NULL,
  updated_at               TIMESTAMPTZ  NOT NULL,
  CONSTRAINT pk_billing_remote_transactions PRIMARY KEY (id),
  CONSTRAINT uq_billing_remote_transactions_key UNIQUE (provider, mode, merchant_id, remote_record_key),
  -- 처음 본 scan 은 같은 상점의 scan 이다
  CONSTRAINT fk_billing_remote_transactions_scan FOREIGN KEY (first_scan_id, provider, mode, merchant_id)
    REFERENCES billing_transaction_scans (id, provider, mode, merchant_id) ON DELETE RESTRICT,
  -- 연결한 시도는 그 root·계약의 시도이고, 그 계약은 이 거래와 같은 상점이다
  CONSTRAINT fk_billing_remote_transactions_attempt FOREIGN KEY (matched_attempt_id, matched_subscription_id, matched_contract_id)
    REFERENCES billing_payment_attempts (id, subscription_id, contract_id) ON DELETE RESTRICT,
  CONSTRAINT fk_billing_remote_transactions_contract
    FOREIGN KEY (matched_contract_id, matched_subscription_id, provider, mode, merchant_id)
    REFERENCES billing_contracts (id, subscription_id, provider, mode, merchant_id) ON DELETE RESTRICT,
  CONSTRAINT fk_billing_remote_transactions_refund FOREIGN KEY (matched_refund_id)
    REFERENCES billing_refunds (id) ON DELETE RESTRICT,
  CONSTRAINT ck_billing_remote_transactions_status CHECK (
    status IN ('RECEIVED', 'MATCHED', 'PENDING_APPLY', 'QUARANTINED')),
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
  CONSTRAINT ck_billing_remote_transactions_reason CHECK (status NOT IN ('QUARANTINED', 'PENDING_APPLY') OR reason IS NOT NULL)
);

-- 분류 tick 이 집는 행
CREATE INDEX ix_billing_remote_transactions_received ON billing_remote_transactions (id) WHERE status = 'RECEIVED';
-- 보고서의 scan 별 건수
CREATE INDEX ix_billing_remote_transactions_scan ON billing_remote_transactions (first_scan_id, status);
-- 연결한 시도 쪽에서 찾기(적용 절반이 쓴다)
CREATE INDEX ix_billing_remote_transactions_attempt
  ON billing_remote_transactions (matched_attempt_id) WHERE matched_attempt_id IS NOT NULL;
