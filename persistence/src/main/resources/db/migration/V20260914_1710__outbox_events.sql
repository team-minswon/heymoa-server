CREATE TABLE outbox_events
(
  id              BIGINT GENERATED ALWAYS AS IDENTITY,

  event_type      VARCHAR(48)                 NOT NULL,

  group_key       VARCHAR(13),
  aggregate_id    VARCHAR(13)                 NOT NULL,

  payload         JSONB                       NOT NULL,

  status          VARCHAR(16)                 NOT NULL DEFAULT 'PENDING',

  retry_count     INTEGER                     NOT NULL DEFAULT 0,
  last_error      VARCHAR(200),

  next_attempt_at TIMESTAMP(6) WITH TIME ZONE NOT NULL DEFAULT now(),

  created_at      TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at      TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  published_at    TIMESTAMP(6) WITH TIME ZONE,

  CONSTRAINT pk_outbox_events PRIMARY KEY (id),
  CONSTRAINT ck_outbox_events_status CHECK (status IN ('PENDING', 'PUBLISHED', 'FAILED')),
  CONSTRAINT ck_outbox_events_published_pair CHECK ((status = 'PUBLISHED') = (published_at IS NOT NULL)),
  CONSTRAINT ck_outbox_events_retry_count CHECK (retry_count >= 0),
  CONSTRAINT ck_outbox_events_payload_size CHECK (length(payload::text) <= 2048)
);

CREATE INDEX idx_outbox_events_pending
  ON outbox_events (next_attempt_at, id)
  WHERE status = 'PENDING';
