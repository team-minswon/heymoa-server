-- 거래 대사의 수집 절반(PRO-75, APP-1561). 새 표 하나라 기존 표·행을 잠그거나 고치지 않는다(billing_payment_attempts·billing_contracts·
-- billing_refunds 는 FK 의 참조 대상일 뿐이다). 되돌릴 때는 billing_remote_transactions 를 DROP 하면 된다(다른 표가 이 표를 참조하지 않는다).
--
-- staging 행 하나 = PG 거래 기록 하나이고 상점 안 원격 거래 키로 유일하다. 수집은 하루 한 번 닫힌 날(KST)을 하루씩 통째로 읽어 이 표에
-- upsert 할 뿐 이어 읽기 상태(scan·cursor)를 두지 않는다(APP-1582 에서 scan 표를 이 파일에서 지웠다 — 어느 공유 DB 에도 적용된 적이 없다).
-- billing_transaction_collection_days 는 날마다 「다 읽었나」만 적는다(APP-1585, 아래).
-- 이 표의 status 는 「우리 기록과 맞대 본 분류」까지이고 금전 효과는 아직 적용하지 않는다.
-- 상태 값은 core `billing/domain/TransactionCollection.kt` 의 RemoteTransactionStatus 와 같다.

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
-- 연결한 시도 쪽에서 찾기(적용 절반이 쓴다)
CREATE INDEX ix_billing_remote_transactions_attempt
  ON billing_remote_transactions (matched_attempt_id) WHERE matched_attempt_id IS NOT NULL;

-- 날짜별 수집 결과(APP-1585). 이어 읽기용이 아니다 — 수집은 날마다 그날을 처음부터 다시 읽는다. 한 번도 다 읽지 못한 채(read_at 이 NULL)
-- 읽는 창(어제부터 billing.collection.days 일) 밖으로 밀려난 날을 알아보려고만 둔다. 창 밖의 행은 수집이 지우며 그런 날을 ERROR 로 알린다.
-- 다른 표가 참조하지 않아 DROP 하면 되돌아간다.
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
