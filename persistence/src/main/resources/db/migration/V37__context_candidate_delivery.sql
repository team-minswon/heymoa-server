-- 후보 변경을 실시간으로 나르기 위한 outbox 보강이다 (APP-459).
--
-- 되돌리기: 기존 행의 값을 덮는 UPDATE 가 없다. `context_outbox_events` 는 V31 이, 이 표가 더하는
-- 컬럼 둘은 여기가 처음 만들므로 되돌릴 원본이 없다. 스케줄러를 끄면(`context-classification
-- .outbox-relay.enabled=false`) REST 정본은 남고 발행만 멈춘다. 컬럼과 표를 실제로 되돌리려면
-- 새 마이그레이션으로 DROP 한다 — 그때 잃는 것은 격리 이력(failed_at·failure_code)뿐이다.

ALTER TABLE context_outbox_events
  ADD COLUMN failed_at TIMESTAMP(6) WITH TIME ZONE,
  ADD COLUMN failure_code VARCHAR(64),
  ADD CONSTRAINT ck_context_outbox_events_header
    CHECK (type = 'CONTEXT_CANDIDATE_OPERATION_COMMITTED' AND event_version = 2),
  ADD CONSTRAINT ck_context_outbox_events_failure_pair
    CHECK ((failed_at IS NULL) = (failure_code IS NULL)),
  ADD CONSTRAINT ck_context_outbox_events_failure_code
    CHECK (failure_code IS NULL OR failure_code IN ('PAYLOAD_DECODE_FAILED', 'TRANSCRIPT_PROJECTION_FAILED')),
  ADD CONSTRAINT ck_context_outbox_events_single_terminal
    CHECK (published_at IS NULL OR failed_at IS NULL);

-- V31 이 만든 `published_at IS NULL` 부분 인덱스를 버린다. 조회 조건에 `failed_at IS NULL` 이
-- 붙어 더 이상 안 맞기 때문이고, 남겨두면 같은 표에 안 쓰이는 인덱스가 하나 더 산다.
-- 되돌리려면 아래 CREATE INDEX 를 지우고 V31 의 정의를 그대로 다시 만들면 된다 — 인덱스라
-- 데이터 손실은 없다.
DROP INDEX idx_context_outbox_events_unpublished;

CREATE INDEX idx_context_outbox_events_pending
  ON context_outbox_events (occurred_at, id)
  WHERE published_at IS NULL AND failed_at IS NULL;

CREATE TABLE context_classification_batch_outbox_events
(
  id            VARCHAR(13)                 NOT NULL,
  note_id       VARCHAR(13)                 NOT NULL,
  run_id        VARCHAR(13)                 NOT NULL,
  type          VARCHAR(48)                 NOT NULL,
  event_version INTEGER                     NOT NULL,
  payload       TEXT                        NOT NULL,
  occurred_at   TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  published_at  TIMESTAMP(6) WITH TIME ZONE,
  failed_at     TIMESTAMP(6) WITH TIME ZONE,
  failure_code  VARCHAR(64),
  CONSTRAINT pk_context_classification_batch_outbox_events PRIMARY KEY (id),
  CONSTRAINT fk_context_classification_batch_outbox_events_note
    FOREIGN KEY (note_id) REFERENCES notes (id) ON DELETE CASCADE,
  CONSTRAINT fk_context_classification_batch_outbox_events_run
    FOREIGN KEY (run_id) REFERENCES context_classification_runs (id) ON DELETE CASCADE,
  CONSTRAINT uk_context_classification_batch_outbox_events_run UNIQUE (run_id),
  CONSTRAINT ck_context_classification_batch_outbox_events_header
    CHECK (type = 'CONTEXT_CLASSIFICATION_BATCH_APPLIED' AND event_version = 1),
  CONSTRAINT ck_context_classification_batch_outbox_events_failure_pair
    CHECK ((failed_at IS NULL) = (failure_code IS NULL)),
  CONSTRAINT ck_context_classification_batch_outbox_events_failure_code
    CHECK (failure_code IS NULL OR failure_code IN ('PAYLOAD_DECODE_FAILED', 'TRANSCRIPT_PROJECTION_FAILED')),
  CONSTRAINT ck_context_classification_batch_outbox_events_single_terminal
    CHECK (published_at IS NULL OR failed_at IS NULL)
);

CREATE INDEX idx_context_classification_batch_outbox_events_pending
  ON context_classification_batch_outbox_events (occurred_at, id)
  WHERE published_at IS NULL AND failed_at IS NULL;
