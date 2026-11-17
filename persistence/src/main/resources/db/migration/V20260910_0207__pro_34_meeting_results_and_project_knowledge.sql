ALTER TABLE diarization_jobs
  ADD COLUMN mapped_at TIMESTAMP(6) WITH TIME ZONE;

CREATE TABLE diarization_segment_mappings
(
  job_id        VARCHAR(13) NOT NULL,
  segment_id    VARCHAR(13) NOT NULL,
  speaker_label TEXT,

  CONSTRAINT pk_diarization_segment_mappings PRIMARY KEY (job_id, segment_id),
  CONSTRAINT fk_diarization_segment_mappings_job
    FOREIGN KEY (job_id) REFERENCES diarization_jobs (id) ON DELETE CASCADE,
  CONSTRAINT fk_diarization_segment_mappings_segment
    FOREIGN KEY (segment_id) REFERENCES transcript_segments (id) ON DELETE CASCADE
);

ALTER TABLE transcript_analysis_runs
  ADD COLUMN completion_order BIGINT;

CREATE UNIQUE INDEX uk_transcript_analysis_runs_note_completion_order
  ON transcript_analysis_runs (note_id, completion_order)
  WHERE completion_order IS NOT NULL;

ALTER TABLE projects
  ADD COLUMN description_revision BIGINT NOT NULL DEFAULT 0,
  ADD COLUMN approval_version     BIGINT NOT NULL DEFAULT 0;

CREATE TABLE meeting_analysis_requests
(
  id              VARCHAR(13)                 NOT NULL,
  note_id         VARCHAR(13)                 NOT NULL,
  requested_by    VARCHAR(13)                 NOT NULL,
  request_body    TEXT                        NOT NULL,
  run_id          VARCHAR(13),
  input_version   TEXT,
  callback_body   TEXT,
  created_at      TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at      TIMESTAMP(6) WITH TIME ZONE NOT NULL,

  CONSTRAINT pk_meeting_analysis_requests PRIMARY KEY (id),
  CONSTRAINT fk_meeting_analysis_requests_note FOREIGN KEY (note_id) REFERENCES notes (id) ON DELETE CASCADE
);

CREATE INDEX idx_meeting_analysis_requests_note ON meeting_analysis_requests (note_id);

CREATE UNIQUE INDEX uk_meeting_analysis_requests_run
  ON meeting_analysis_requests (run_id)
  WHERE run_id IS NOT NULL;

CREATE TABLE meeting_approvals
(
  id               VARCHAR(13)                 NOT NULL,
  project_id       VARCHAR(13)                 NOT NULL,
  note_id          VARCHAR(13)                 NOT NULL,
  approved_by      VARCHAR(13)                 NOT NULL,
  request_body     TEXT                        NOT NULL,
  approval_version BIGINT                      NOT NULL,
  created_at       TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at       TIMESTAMP(6) WITH TIME ZONE NOT NULL,

  CONSTRAINT pk_meeting_approvals PRIMARY KEY (id),
  CONSTRAINT fk_meeting_approvals_project FOREIGN KEY (project_id) REFERENCES projects (id) ON DELETE CASCADE,
  CONSTRAINT fk_meeting_approvals_note FOREIGN KEY (note_id) REFERENCES notes (id) ON DELETE RESTRICT,
  CONSTRAINT fk_meeting_approvals_approved_by FOREIGN KEY (approved_by) REFERENCES users (id),
  CONSTRAINT uk_meeting_approvals_note UNIQUE (note_id)
);

CREATE TABLE project_tasks
(
  id                   VARCHAR(13)                 NOT NULL,
  project_id           VARCHAR(13)                 NOT NULL,
  revision             BIGINT                      NOT NULL,
  content              TEXT                        NOT NULL,
  task_status          VARCHAR(16)                 NOT NULL,
  assignee_type        VARCHAR(16),
  assignee_id          VARCHAR(13),
  assignee_label       VARCHAR(8),
  due_date             DATE,
  created_at           TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at           TIMESTAMP(6) WITH TIME ZONE NOT NULL,

  CONSTRAINT pk_project_tasks PRIMARY KEY (id),
  CONSTRAINT fk_project_tasks_project FOREIGN KEY (project_id) REFERENCES projects (id) ON DELETE CASCADE
);

CREATE INDEX idx_project_tasks_project ON project_tasks (project_id, id);

CREATE TABLE project_task_revisions
(
  id            VARCHAR(13)                 NOT NULL,
  task_id       VARCHAR(13)                 NOT NULL,
  revision      BIGINT                      NOT NULL,
  approval_id   VARCHAR(13),
  changed_by    VARCHAR(13),
  content       TEXT                        NOT NULL,
  task_status   VARCHAR(16)                 NOT NULL,
  assignee_type        VARCHAR(16),
  assignee_id          VARCHAR(13),
  assignee_label       VARCHAR(8),
  due_date             DATE,
  created_at    TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at    TIMESTAMP(6) WITH TIME ZONE NOT NULL,

  CONSTRAINT pk_project_task_revisions PRIMARY KEY (id),
  CONSTRAINT fk_project_task_revisions_task FOREIGN KEY (task_id) REFERENCES project_tasks (id) ON DELETE CASCADE,
  CONSTRAINT fk_project_task_revisions_approval FOREIGN KEY (approval_id) REFERENCES meeting_approvals (id),
  CONSTRAINT uk_project_task_revisions_revision UNIQUE (task_id, revision)
);

CREATE TABLE meeting_reviews
(
  id          VARCHAR(13)                 NOT NULL,
  note_id     VARCHAR(13)                 NOT NULL,
  revision    BIGINT                      NOT NULL,
  approval_id VARCHAR(13),
  created_at  TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at  TIMESTAMP(6) WITH TIME ZONE NOT NULL,

  CONSTRAINT pk_meeting_reviews PRIMARY KEY (id),
  CONSTRAINT fk_meeting_reviews_note FOREIGN KEY (note_id) REFERENCES notes (id) ON DELETE CASCADE,
  CONSTRAINT fk_meeting_reviews_approval FOREIGN KEY (approval_id) REFERENCES meeting_approvals (id),
  CONSTRAINT uk_meeting_reviews_note UNIQUE (note_id)
);

CREATE TABLE meeting_review_items
(
  item_id              VARCHAR(13)                 NOT NULL,
  review_id            VARCHAR(13)                 NOT NULL,
  revision             BIGINT                      NOT NULL,
  kind                 VARCHAR(24)                 NOT NULL,
  content              TEXT                        NOT NULL,
  included             BOOLEAN                     NOT NULL,
  proposal_id          VARCHAR(13),
  proposal_revision    BIGINT,
  authored_by_user_id  VARCHAR(13),
  edited               BOOLEAN                     NOT NULL,
  assignee_type        VARCHAR(16),
  assignee_id          VARCHAR(13),
  assignee_label       VARCHAR(8),
  due_date             DATE,
  task_id              VARCHAR(13),
  task_revision        BIGINT,
  ended_at             TIMESTAMP(6) WITH TIME ZONE,
  ended_by_approval_id VARCHAR(13),
  created_at           TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at           TIMESTAMP(6) WITH TIME ZONE NOT NULL,

  CONSTRAINT pk_meeting_review_items PRIMARY KEY (item_id),
  CONSTRAINT fk_meeting_review_items_review FOREIGN KEY (review_id) REFERENCES meeting_reviews (id) ON DELETE CASCADE,
  CONSTRAINT fk_meeting_review_items_proposal
    FOREIGN KEY (proposal_id, proposal_revision) REFERENCES proposals (proposal_id, revision),
  CONSTRAINT fk_meeting_review_items_task FOREIGN KEY (task_id) REFERENCES project_tasks (id),
  CONSTRAINT fk_meeting_review_items_ended_by FOREIGN KEY (ended_by_approval_id) REFERENCES meeting_approvals (id)
);

CREATE INDEX idx_meeting_review_items_review ON meeting_review_items (review_id);
CREATE INDEX idx_meeting_review_items_task ON meeting_review_items (task_id);

CREATE TABLE meeting_review_item_citations
(
  item_id    VARCHAR(13) NOT NULL,
  segment_id VARCHAR(13) NOT NULL,
  role       VARCHAR(16) NOT NULL,

  CONSTRAINT pk_meeting_review_item_citations PRIMARY KEY (item_id, segment_id, role),
  CONSTRAINT fk_meeting_review_item_citations_item
    FOREIGN KEY (item_id) REFERENCES meeting_review_items (item_id) ON DELETE CASCADE,
  CONSTRAINT fk_meeting_review_item_citations_segment FOREIGN KEY (segment_id) REFERENCES transcript_segments (id)
);

CREATE TABLE meeting_review_item_decisions
(
  item_id   VARCHAR(13) NOT NULL,
  target_id VARCHAR(13) NOT NULL,
  decision  VARCHAR(16) NOT NULL,

  CONSTRAINT pk_meeting_review_item_decisions PRIMARY KEY (item_id, target_id),
  CONSTRAINT fk_meeting_review_item_decisions_item
    FOREIGN KEY (item_id) REFERENCES meeting_review_items (item_id) ON DELETE CASCADE
);

CREATE TABLE knowledge_relations
(
  id                   VARCHAR(13)                 NOT NULL,
  project_id           VARCHAR(13)                 NOT NULL,
  approval_id          VARCHAR(13)                 NOT NULL,
  source_kind          VARCHAR(8)                  NOT NULL,
  source_id            VARCHAR(13)                 NOT NULL,
  target_kind          VARCHAR(8)                  NOT NULL,
  target_id            VARCHAR(13)                 NOT NULL,
  kind                 TEXT                        NOT NULL,
  label                TEXT                        NOT NULL,
  definition_version   BIGINT                      NOT NULL,
  reason               TEXT                        NOT NULL,
  conditions           TEXT,
  created_at           TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at           TIMESTAMP(6) WITH TIME ZONE NOT NULL,

  CONSTRAINT pk_knowledge_relations PRIMARY KEY (id),
  CONSTRAINT fk_knowledge_relations_project FOREIGN KEY (project_id) REFERENCES projects (id) ON DELETE CASCADE,
  CONSTRAINT fk_knowledge_relations_approval FOREIGN KEY (approval_id) REFERENCES meeting_approvals (id)
);

CREATE INDEX idx_knowledge_relations_project ON knowledge_relations (project_id, id);
CREATE INDEX idx_knowledge_relations_source ON knowledge_relations (project_id, source_id);
CREATE INDEX idx_knowledge_relations_target ON knowledge_relations (project_id, target_id);
CREATE INDEX idx_knowledge_relations_approval ON knowledge_relations (approval_id);

CREATE TABLE knowledge_relation_evidence
(
  relation_id VARCHAR(13) NOT NULL,
  segment_id  VARCHAR(13) NOT NULL,

  CONSTRAINT pk_knowledge_relation_evidence PRIMARY KEY (relation_id, segment_id),
  CONSTRAINT fk_knowledge_relation_evidence_relation
    FOREIGN KEY (relation_id) REFERENCES knowledge_relations (id) ON DELETE CASCADE,
  CONSTRAINT fk_knowledge_relation_evidence_segment FOREIGN KEY (segment_id) REFERENCES transcript_segments (id)
);

CREATE TABLE project_analysis_requests
(
  id                   VARCHAR(13)                 NOT NULL,
  project_id           VARCHAR(13)                 NOT NULL,
  requested_by         VARCHAR(13)                 NOT NULL,
  purpose              VARCHAR(24)                 NOT NULL,
  description_revision BIGINT                      NOT NULL,
  approval_version     BIGINT                      NOT NULL,
  request_body         TEXT                        NOT NULL,
  run_id               VARCHAR(13),
  input_version        TEXT,
  callback_body        TEXT,
  created_at           TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at           TIMESTAMP(6) WITH TIME ZONE NOT NULL,

  CONSTRAINT pk_project_analysis_requests PRIMARY KEY (id),
  CONSTRAINT fk_project_analysis_requests_project FOREIGN KEY (project_id) REFERENCES projects (id) ON DELETE CASCADE
);

CREATE INDEX idx_project_analysis_requests_project ON project_analysis_requests (project_id);

CREATE UNIQUE INDEX uk_project_analysis_requests_run
  ON project_analysis_requests (run_id)
  WHERE run_id IS NOT NULL;

CREATE TABLE project_concept_summaries
(
  project_id                    VARCHAR(13)                 NOT NULL,
  status                        VARCHAR(24)                 NOT NULL,
  generation_request_id         VARCHAR(13),
  generation_error_code         TEXT,
  generation_unavailable_reason TEXT,
  success_request_id            VARCHAR(13),
  success_result_version        TEXT,
  success_criteria              TEXT,
  created_at                    TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at                    TIMESTAMP(6) WITH TIME ZONE NOT NULL,

  CONSTRAINT pk_project_concept_summaries PRIMARY KEY (project_id),
  CONSTRAINT fk_project_concept_summaries_project FOREIGN KEY (project_id) REFERENCES projects (id) ON DELETE CASCADE,
  CONSTRAINT fk_project_concept_summaries_generation
    FOREIGN KEY (generation_request_id) REFERENCES project_analysis_requests (id),
  CONSTRAINT fk_project_concept_summaries_success
    FOREIGN KEY (success_request_id) REFERENCES project_analysis_requests (id)
);

CREATE TABLE project_summary_statements
(
  id          VARCHAR(13)                 NOT NULL,
  request_id  VARCHAR(13)                 NOT NULL,
  section     VARCHAR(24)                 NOT NULL,
  title       TEXT                        NOT NULL,
  explanation TEXT                        NOT NULL,
  created_at  TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at  TIMESTAMP(6) WITH TIME ZONE NOT NULL,

  CONSTRAINT pk_project_summary_statements PRIMARY KEY (id),
  CONSTRAINT fk_project_summary_statements_request
    FOREIGN KEY (request_id) REFERENCES project_analysis_requests (id) ON DELETE CASCADE
);

CREATE INDEX idx_project_summary_statements_request ON project_summary_statements (request_id);

CREATE TABLE project_summary_statement_sources
(
  id            VARCHAR(13) NOT NULL,
  statement_id  VARCHAR(13) NOT NULL,
  type          VARCHAR(16) NOT NULL,
  revision      BIGINT,
  item_id       VARCHAR(13),
  item_revision BIGINT,
  created_at    TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at    TIMESTAMP(6) WITH TIME ZONE NOT NULL,

  CONSTRAINT pk_project_summary_statement_sources PRIMARY KEY (id),
  CONSTRAINT fk_project_summary_statement_sources_statement
    FOREIGN KEY (statement_id) REFERENCES project_summary_statements (id) ON DELETE CASCADE
);

CREATE INDEX idx_project_summary_statement_sources_statement ON project_summary_statement_sources (statement_id);

CREATE TABLE project_summary_statement_source_evidence
(
  source_id  VARCHAR(13) NOT NULL,
  segment_id VARCHAR(13) NOT NULL,

  CONSTRAINT pk_project_summary_statement_source_evidence PRIMARY KEY (source_id, segment_id),
  CONSTRAINT fk_project_summary_statement_source_evidence_source
    FOREIGN KEY (source_id) REFERENCES project_summary_statement_sources (id) ON DELETE CASCADE,
  CONSTRAINT fk_project_summary_statement_source_evidence_segment
    FOREIGN KEY (segment_id) REFERENCES transcript_segments (id)
);

CREATE TABLE note_agendas
(
  id         VARCHAR(13)                 NOT NULL,
  note_id    VARCHAR(13)                 NOT NULL,
  content    VARCHAR(1000)               NOT NULL,
  created_by VARCHAR(13)                 NOT NULL,
  created_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,

  CONSTRAINT pk_note_agendas PRIMARY KEY (id),
  CONSTRAINT fk_note_agendas_note FOREIGN KEY (note_id) REFERENCES notes (id) ON DELETE CASCADE
);

CREATE INDEX idx_note_agendas_note ON note_agendas (note_id, id);
