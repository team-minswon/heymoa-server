CREATE TABLE diarization_jobs
(
  id                VARCHAR(13)                 NOT NULL,
  note_id           VARCHAR(13)                 NOT NULL,

  stage             VARCHAR(16)                 NOT NULL,
  outcome           VARCHAR(16),

  merged_s3_key     TEXT,
  merged_samples    BIGINT,
  merged_resampled  BOOLEAN                     NOT NULL DEFAULT FALSE,

  provider_job_id   TEXT,
  submitted_at      TIMESTAMP(6) WITH TIME ZONE,

  lease_owner       TEXT,
  lease_expires_at  TIMESTAMP(6) WITH TIME ZONE,

  failure_reason    TEXT,
  created_at        TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at        TIMESTAMP(6) WITH TIME ZONE NOT NULL,

  CONSTRAINT pk_diarization_jobs PRIMARY KEY (id),
  CONSTRAINT fk_diarization_jobs_note FOREIGN KEY (note_id) REFERENCES notes (id) ON DELETE CASCADE,
  CONSTRAINT uk_diarization_jobs_note UNIQUE (note_id),
  CONSTRAINT ck_diarization_jobs_stage
    CHECK (stage IN ('READY', 'ASSEMBLING', 'SUBMITTED', 'AWAITING_REVIEW', 'CONFIRMED')),
  CONSTRAINT ck_diarization_jobs_outcome
    CHECK (outcome IS NULL OR outcome IN ('SUCCEEDED', 'FAILED')),
  CONSTRAINT ck_diarization_jobs_merged_samples CHECK (merged_samples IS NULL OR merged_samples > 0)
);

CREATE INDEX idx_diarization_jobs_pickup ON diarization_jobs (stage, lease_expires_at, created_at);
CREATE INDEX idx_diarization_jobs_submitted ON diarization_jobs (submitted_at) WHERE provider_job_id IS NOT NULL;

CREATE TABLE diarization_turns
(
  id                  VARCHAR(13)                 NOT NULL,
  diarization_job_id  VARCHAR(13)                 NOT NULL,
  note_id             VARCHAR(13)                 NOT NULL,
  speaker_label       VARCHAR(8)                  NOT NULL,
  started_at_ms       BIGINT                      NOT NULL,
  ended_at_ms         BIGINT                      NOT NULL,
  created_at          TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at          TIMESTAMP(6) WITH TIME ZONE NOT NULL,

  CONSTRAINT pk_diarization_turns PRIMARY KEY (id),
  CONSTRAINT fk_diarization_turns_job
    FOREIGN KEY (diarization_job_id) REFERENCES diarization_jobs (id) ON DELETE CASCADE,
  CONSTRAINT fk_diarization_turns_note FOREIGN KEY (note_id) REFERENCES notes (id) ON DELETE CASCADE,
  CONSTRAINT ck_diarization_turns_span CHECK (ended_at_ms >= started_at_ms),
  CONSTRAINT ck_diarization_turns_start CHECK (started_at_ms >= 0)
);

CREATE INDEX idx_diarization_turns_note_span ON diarization_turns (note_id, started_at_ms, ended_at_ms);
