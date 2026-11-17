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
