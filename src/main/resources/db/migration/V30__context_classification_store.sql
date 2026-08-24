CREATE TABLE context_classification_runs
(
  id                   VARCHAR(13)                 NOT NULL,
  run_key              VARCHAR(64)                 NOT NULL,
  note_id              VARCHAR(13)                 NOT NULL,
  payload_hash         VARCHAR(64)                 NOT NULL,
  snapshot_key         VARCHAR(64),
  status               VARCHAR(24)                 NOT NULL,
  applied_count        INTEGER,
  applied_semantic_unit_count INTEGER,
  applied_at           TIMESTAMP(6) WITH TIME ZONE,
  drop_count           INTEGER,
  candidate_ids_json   TEXT,
  terminal_http_status INTEGER,
  terminal_error_code  VARCHAR(64),
  terminal_body        TEXT,
  created_at           TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at           TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_context_classification_runs PRIMARY KEY (id),
  CONSTRAINT uk_context_classification_runs_run_key UNIQUE (run_key),
  CONSTRAINT fk_context_classification_runs_note FOREIGN KEY (note_id) REFERENCES notes (id) ON DELETE CASCADE
);

CREATE INDEX idx_context_classification_runs_note_created
  ON context_classification_runs (note_id, created_at);

CREATE TABLE context_candidates
(
  id                         VARCHAR(13)                 NOT NULL,
  note_id                    VARCHAR(13)                 NOT NULL,
  kind                       VARCHAR(24)                 NOT NULL,
  status                     VARCHAR(16)                 NOT NULL,
  close_reason               VARCHAR(16),
  current_revision_no        BIGINT                      NOT NULL,
  created_sequence           BIGINT                      NOT NULL,
  last_evidence_sequence     BIGINT                      NOT NULL,
  ai_semantic_revision_count INTEGER                     NOT NULL,
  created_at                 TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at                 TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_context_candidates PRIMARY KEY (id),
  CONSTRAINT fk_context_candidates_note FOREIGN KEY (note_id) REFERENCES notes (id) ON DELETE CASCADE,
  CONSTRAINT ck_context_candidates_revision CHECK (current_revision_no > 0),
  CONSTRAINT ck_context_candidates_sequences CHECK (created_sequence > 0 AND last_evidence_sequence > 0)
);

CREATE INDEX idx_context_candidates_note_status
  ON context_candidates (note_id, status);

CREATE TABLE context_candidate_revisions
(
  id            VARCHAR(13)                 NOT NULL,
  candidate_id  VARCHAR(13)                 NOT NULL,
  revision_no   BIGINT                      NOT NULL,
  content       VARCHAR(500)                NOT NULL,
  run_id        VARCHAR(13)                 NOT NULL,
  operation_id  VARCHAR(80)                 NOT NULL,
  operation     VARCHAR(16)                 NOT NULL,
  created_at    TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at    TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_context_candidate_revisions PRIMARY KEY (id),
  CONSTRAINT uk_context_candidate_revisions_candidate_no UNIQUE (candidate_id, revision_no),
  CONSTRAINT fk_context_candidate_revisions_candidate FOREIGN KEY (candidate_id) REFERENCES context_candidates (id) ON DELETE CASCADE,
  CONSTRAINT fk_context_candidate_revisions_run FOREIGN KEY (run_id) REFERENCES context_classification_runs (id)
);

CREATE TABLE context_candidate_evidence
(
  id                    VARCHAR(13)                 NOT NULL,
  candidate_revision_id VARCHAR(13)                 NOT NULL,
  segment_id            VARCHAR(13)                 NOT NULL,
  evidence_role         VARCHAR(16)                 NOT NULL,
  line_no               INTEGER                     NOT NULL,
  line_source           VARCHAR(8)                  NOT NULL,
  start_offset          INTEGER                     NOT NULL,
  end_offset            INTEGER                     NOT NULL,
  rendered_text_hash    VARCHAR(64)                 NOT NULL,
  run_id                VARCHAR(13)                 NOT NULL,
  created_at            TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at            TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_context_candidate_evidence PRIMARY KEY (id),
  CONSTRAINT uk_context_candidate_evidence_anchor UNIQUE (candidate_revision_id, segment_id, evidence_role),
  CONSTRAINT fk_context_candidate_evidence_revision FOREIGN KEY (candidate_revision_id) REFERENCES context_candidate_revisions (id) ON DELETE CASCADE,
  CONSTRAINT fk_context_candidate_evidence_segment FOREIGN KEY (segment_id) REFERENCES transcript_segments (id),
  CONSTRAINT fk_context_candidate_evidence_run FOREIGN KEY (run_id) REFERENCES context_classification_runs (id)
);

CREATE TABLE context_candidate_anchors
(
  id                    VARCHAR(13)                 NOT NULL,
  candidate_revision_id VARCHAR(13)                 NOT NULL,
  segment_id            VARCHAR(13)                 NOT NULL,
  line_no               INTEGER                     NOT NULL,
  line_source           VARCHAR(8)                  NOT NULL,
  start_offset          INTEGER                     NOT NULL,
  end_offset            INTEGER                     NOT NULL,
  rendered_text_hash    VARCHAR(64)                 NOT NULL,
  run_id                VARCHAR(13)                 NOT NULL,
  created_at            TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at            TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_context_candidate_anchors PRIMARY KEY (id),
  CONSTRAINT uk_context_candidate_anchors_anchor UNIQUE (candidate_revision_id, segment_id),
  CONSTRAINT fk_context_candidate_anchors_revision FOREIGN KEY (candidate_revision_id) REFERENCES context_candidate_revisions (id) ON DELETE CASCADE,
  CONSTRAINT fk_context_candidate_anchors_segment FOREIGN KEY (segment_id) REFERENCES transcript_segments (id),
  CONSTRAINT fk_context_candidate_anchors_run FOREIGN KEY (run_id) REFERENCES context_classification_runs (id)
);

CREATE TABLE context_run_drops
(
  id             VARCHAR(13)                 NOT NULL,
  run_id         VARCHAR(13)                 NOT NULL,
  output_ordinal INTEGER                     NOT NULL,
  reason         VARCHAR(40)                 NOT NULL,
  created_at     TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at     TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_context_run_drops PRIMARY KEY (id),
  CONSTRAINT uk_context_run_drops_ordinal UNIQUE (run_id, output_ordinal),
  CONSTRAINT fk_context_run_drops_run FOREIGN KEY (run_id) REFERENCES context_classification_runs (id) ON DELETE CASCADE
);

CREATE TABLE context_resolutions
(
  id                          VARCHAR(13)                 NOT NULL,
  run_id                      VARCHAR(13)                 NOT NULL,
  operation_id                VARCHAR(80)                 NOT NULL,
  question_candidate_id       VARCHAR(13)                 NOT NULL,
  closed_question_revision_no BIGINT                      NOT NULL,
  created_at                  TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at                  TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_context_resolutions PRIMARY KEY (id),
  CONSTRAINT fk_context_resolutions_run FOREIGN KEY (run_id) REFERENCES context_classification_runs (id),
  CONSTRAINT fk_context_resolutions_question FOREIGN KEY (question_candidate_id) REFERENCES context_candidates (id)
);

CREATE TABLE context_resolution_results
(
  resolution_id      VARCHAR(13) NOT NULL,
  result_ordinal     INTEGER     NOT NULL,
  result_candidate_id VARCHAR(13) NOT NULL,
  created_revision_no BIGINT     NOT NULL,
  CONSTRAINT pk_context_resolution_results PRIMARY KEY (resolution_id, result_ordinal),
  CONSTRAINT fk_context_resolution_results_resolution FOREIGN KEY (resolution_id) REFERENCES context_resolutions (id) ON DELETE CASCADE,
  CONSTRAINT fk_context_resolution_results_candidate FOREIGN KEY (result_candidate_id) REFERENCES context_candidates (id)
);

CREATE TABLE context_outbox_events
(
  id           VARCHAR(13)                 NOT NULL,
  note_id      VARCHAR(13)                 NOT NULL,
  run_id       VARCHAR(13)                 NOT NULL,
  type         VARCHAR(48)                 NOT NULL,
  payload      TEXT                        NOT NULL,
  occurred_at  TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  published_at TIMESTAMP(6) WITH TIME ZONE,
  CONSTRAINT pk_context_outbox_events PRIMARY KEY (id),
  CONSTRAINT fk_context_outbox_events_note FOREIGN KEY (note_id) REFERENCES notes (id) ON DELETE CASCADE,
  CONSTRAINT fk_context_outbox_events_run FOREIGN KEY (run_id) REFERENCES context_classification_runs (id)
);

CREATE INDEX idx_context_outbox_events_unpublished
  ON context_outbox_events (occurred_at, id)
  WHERE published_at IS NULL;
