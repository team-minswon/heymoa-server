CREATE TABLE transcript_gaps
(
  id                       VARCHAR(13)                 NOT NULL,
  transcription_session_id VARCHAR(13)                 NOT NULL,
  epoch                    INT                         NOT NULL,
  kind                     VARCHAR(16)                 NOT NULL,
  started_at_ms            BIGINT                      NOT NULL,
  ended_at_ms              BIGINT                      NOT NULL,
  created_at               TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at               TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_transcript_gaps PRIMARY KEY (id),
  CONSTRAINT fk_transcript_gaps_session
    FOREIGN KEY (transcription_session_id) REFERENCES transcription_sessions (id) ON DELETE CASCADE,
  CONSTRAINT ck_transcript_gaps_kind CHECK (kind IN ('TRIM', 'NOT_SENT', 'UNANSWERED')),
  CONSTRAINT ck_transcript_gaps_span CHECK (started_at_ms >= 0 AND ended_at_ms > started_at_ms)
);

CREATE INDEX idx_transcript_gaps_session ON transcript_gaps (transcription_session_id);
