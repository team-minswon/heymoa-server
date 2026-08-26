CREATE TABLE context_classification_runs
(
  id                   VARCHAR(13)                 NOT NULL,
  run_key              VARCHAR(13)                 NOT NULL,
  note_id              VARCHAR(13)                 NOT NULL,
  payload_hash         VARCHAR(64)                 NOT NULL,
  snapshot_key         VARCHAR(64),
  from_sequence        BIGINT,
  to_sequence          BIGINT,
  raw_delta_saturated  BOOLEAN,
  semantic_unit_saturated BOOLEAN,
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
  CONSTRAINT ck_context_candidates_sequences CHECK (created_sequence > 0 AND last_evidence_sequence > 0),
  CONSTRAINT ck_context_candidates_status CHECK (
    (status = 'OPEN' AND close_reason IS NULL)
    OR (status = 'CLOSED' AND close_reason = 'RETRACTED')
    OR (kind = 'QUESTION' AND status = 'CLOSED' AND close_reason = 'RESOLVED')
  )
);

CREATE INDEX idx_context_candidates_note_status
  ON context_candidates (note_id, status);

CREATE TABLE context_operation_events
(
  run_id         VARCHAR(13)                 NOT NULL,
  output_ordinal INTEGER                     NOT NULL,
  operation      VARCHAR(16)                 NOT NULL,
  created_at     TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_context_operation_events PRIMARY KEY (run_id, output_ordinal),
  CONSTRAINT fk_context_operation_events_run FOREIGN KEY (run_id) REFERENCES context_classification_runs (id) ON DELETE CASCADE
);

CREATE TABLE context_candidate_revisions
(
  id                         VARCHAR(13)                 NOT NULL,
  candidate_id               VARCHAR(13)                 NOT NULL,
  revision_no                BIGINT                      NOT NULL,
  kind                       VARCHAR(24)                 NOT NULL,
  status                     VARCHAR(16)                 NOT NULL,
  close_reason               VARCHAR(16),
  content                    VARCHAR(500)                NOT NULL,
  origin                     VARCHAR(24)                 NOT NULL,
  actor_type                 VARCHAR(16)                 NOT NULL,
  actor_id                   VARCHAR(13),
  source_run_key             VARCHAR(13),
  workspace_id               VARCHAR(13)                 NOT NULL,
  project_id                 VARCHAR(13)                 NOT NULL,
  note_id                    VARCHAR(13)                 NOT NULL,
  created_sequence           BIGINT                      NOT NULL,
  last_evidence_sequence     BIGINT                      NOT NULL,
  ai_semantic_revision_count INTEGER                     NOT NULL,
  revision_source            VARCHAR(16)                 NOT NULL,
  run_id                     VARCHAR(13)                 NOT NULL,
  output_ordinal             INTEGER                     NOT NULL,
  operation                  VARCHAR(16)                 NOT NULL,
  created_at                 TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at                 TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_context_candidate_revisions PRIMARY KEY (id),
  CONSTRAINT uk_context_candidate_revisions_candidate_no UNIQUE (candidate_id, revision_no),
  CONSTRAINT fk_context_candidate_revisions_candidate FOREIGN KEY (candidate_id) REFERENCES context_candidates (id) ON DELETE CASCADE,
  CONSTRAINT fk_context_candidate_revisions_run FOREIGN KEY (run_id) REFERENCES context_classification_runs (id) ON DELETE CASCADE,
  CONSTRAINT fk_context_candidate_revisions_operation FOREIGN KEY (run_id, output_ordinal) REFERENCES context_operation_events (run_id, output_ordinal) ON DELETE CASCADE,
  CONSTRAINT ck_context_candidate_revisions_status CHECK (
    (status = 'OPEN' AND close_reason IS NULL)
    OR (status = 'CLOSED' AND close_reason = 'RETRACTED')
    OR (kind = 'QUESTION' AND status = 'CLOSED' AND close_reason = 'RESOLVED')
  ),
  CONSTRAINT ck_context_candidate_revisions_origin CHECK (
    (origin = 'AI_CLASSIFIER' AND actor_type = 'AI' AND actor_id IS NULL AND source_run_key IS NOT NULL)
    OR (origin = 'HUMAN' AND actor_type = 'HUMAN' AND actor_id IS NOT NULL AND source_run_key IS NULL)
    OR (origin = 'SYSTEM' AND actor_type = 'SYSTEM' AND actor_id IS NULL AND source_run_key IS NULL)
  )
);

CREATE TABLE context_operation_revision_links
(
  run_id             VARCHAR(13) NOT NULL,
  output_ordinal     INTEGER     NOT NULL,
  candidate_id       VARCHAR(13) NOT NULL,
  candidate_revision BIGINT      NOT NULL,
  revision_role      VARCHAR(8)  NOT NULL,
  CONSTRAINT pk_context_operation_revision_links PRIMARY KEY (run_id, output_ordinal, revision_role),
  CONSTRAINT fk_context_operation_revision_links_operation FOREIGN KEY (run_id, output_ordinal) REFERENCES context_operation_events (run_id, output_ordinal) ON DELETE CASCADE,
  CONSTRAINT fk_context_operation_revision_links_revision FOREIGN KEY (candidate_id, candidate_revision) REFERENCES context_candidate_revisions (candidate_id, revision_no) ON DELETE CASCADE,
  CONSTRAINT ck_context_operation_revision_links_role CHECK (revision_role IN ('FROM', 'TO'))
);

CREATE UNIQUE INDEX uk_context_operation_revision_links_to_revision
  ON context_operation_revision_links (candidate_id, candidate_revision)
  WHERE revision_role = 'TO';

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
  output_ordinal        INTEGER                     NOT NULL,
  created_at            TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at            TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_context_candidate_evidence PRIMARY KEY (id),
  CONSTRAINT uk_context_candidate_evidence_anchor UNIQUE (candidate_revision_id, segment_id, evidence_role),
  CONSTRAINT fk_context_candidate_evidence_revision FOREIGN KEY (candidate_revision_id) REFERENCES context_candidate_revisions (id) ON DELETE CASCADE,
  -- 노트 삭제는 notes -> transcription_sessions -> transcript_segments cascade(V18)로 지운다.
  -- 여기에 ON DELETE 를 안 걸면 후보가 하나라도 생긴 회의를 영영 지울 수 없다.
  -- evidence 는 revision 에 종속된 부기라 segment 와 함께 사라지는 것이 맞다.
  CONSTRAINT fk_context_candidate_evidence_segment FOREIGN KEY (segment_id)
    REFERENCES transcript_segments (id) ON DELETE CASCADE,
  CONSTRAINT fk_context_candidate_evidence_run FOREIGN KEY (run_id) REFERENCES context_classification_runs (id) ON DELETE CASCADE,
  CONSTRAINT fk_context_candidate_evidence_operation FOREIGN KEY (run_id, output_ordinal)
    REFERENCES context_operation_events (run_id, output_ordinal) ON DELETE CASCADE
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
  output_ordinal        INTEGER                     NOT NULL,
  created_at            TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at            TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_context_candidate_anchors PRIMARY KEY (id),
  CONSTRAINT uk_context_candidate_anchors_anchor UNIQUE (candidate_revision_id, segment_id),
  CONSTRAINT fk_context_candidate_anchors_revision FOREIGN KEY (candidate_revision_id) REFERENCES context_candidate_revisions (id) ON DELETE CASCADE,
  CONSTRAINT fk_context_candidate_anchors_segment FOREIGN KEY (segment_id)
    REFERENCES transcript_segments (id) ON DELETE CASCADE,
  CONSTRAINT fk_context_candidate_anchors_run FOREIGN KEY (run_id) REFERENCES context_classification_runs (id) ON DELETE CASCADE,
  CONSTRAINT fk_context_candidate_anchors_operation FOREIGN KEY (run_id, output_ordinal)
    REFERENCES context_operation_events (run_id, output_ordinal) ON DELETE CASCADE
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
  output_ordinal              INTEGER                     NOT NULL,
  question_candidate_id       VARCHAR(13)                 NOT NULL,
  closed_question_revision_no BIGINT                      NOT NULL,
  created_at                  TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at                  TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_context_resolutions PRIMARY KEY (id),
  CONSTRAINT fk_context_resolutions_run FOREIGN KEY (run_id) REFERENCES context_classification_runs (id) ON DELETE CASCADE,
  CONSTRAINT fk_context_resolutions_operation FOREIGN KEY (run_id, output_ordinal) REFERENCES context_operation_events (run_id, output_ordinal) ON DELETE CASCADE,
  CONSTRAINT fk_context_resolutions_question_revision FOREIGN KEY (question_candidate_id, closed_question_revision_no) REFERENCES context_candidate_revisions (candidate_id, revision_no) ON DELETE CASCADE,
  CONSTRAINT uk_context_resolutions_operation UNIQUE (run_id, output_ordinal),
  CONSTRAINT uk_context_resolutions_question_revision UNIQUE (question_candidate_id, closed_question_revision_no)
);

CREATE TABLE context_resolution_results
(
  resolution_id      VARCHAR(13) NOT NULL,
  result_ordinal     INTEGER     NOT NULL,
  result_candidate_id VARCHAR(13) NOT NULL,
  created_revision_no BIGINT     NOT NULL,
  CONSTRAINT pk_context_resolution_results PRIMARY KEY (resolution_id, result_ordinal),
  CONSTRAINT fk_context_resolution_results_resolution FOREIGN KEY (resolution_id) REFERENCES context_resolutions (id) ON DELETE CASCADE,
  CONSTRAINT fk_context_resolution_results_candidate_revision FOREIGN KEY (result_candidate_id, created_revision_no) REFERENCES context_candidate_revisions (candidate_id, revision_no) ON DELETE CASCADE,
  CONSTRAINT uk_context_resolution_results_candidate_revision UNIQUE (result_candidate_id, created_revision_no)
);

CREATE TABLE context_outbox_events
(
  id           VARCHAR(13)                 NOT NULL,
  note_id      VARCHAR(13)                 NOT NULL,
  run_id       VARCHAR(13)                 NOT NULL,
  output_ordinal INTEGER                   NOT NULL,
  type         VARCHAR(48)                 NOT NULL,
  event_version INTEGER                    NOT NULL,
  payload      TEXT                        NOT NULL,
  occurred_at  TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  published_at TIMESTAMP(6) WITH TIME ZONE,
  CONSTRAINT pk_context_outbox_events PRIMARY KEY (id),
  CONSTRAINT fk_context_outbox_events_note FOREIGN KEY (note_id) REFERENCES notes (id) ON DELETE CASCADE,
  CONSTRAINT fk_context_outbox_events_run FOREIGN KEY (run_id) REFERENCES context_classification_runs (id) ON DELETE CASCADE,
  CONSTRAINT fk_context_outbox_events_operation FOREIGN KEY (run_id, output_ordinal) REFERENCES context_operation_events (run_id, output_ordinal) ON DELETE CASCADE,
  CONSTRAINT uk_context_outbox_events_operation UNIQUE (run_id, output_ordinal)
);

CREATE INDEX idx_context_outbox_events_unpublished
  ON context_outbox_events (occurred_at, id)
  WHERE published_at IS NULL;
