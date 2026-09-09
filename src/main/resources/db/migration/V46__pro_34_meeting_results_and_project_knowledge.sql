-- 회의 분석 요청·검토본·승인 지식·승인 기록·프로젝트 요약·비교 요청.
--
-- 노트의 자식은 노트와, 프로젝트의 자식은 프로젝트와 함께 지운다.
-- 승인 근거와 승인 기록의 note_id 만 RESTRICT 다 — 승인이 난 회의의 삭제는 관계 공백을 재연결하는
-- 구조가 생길 때까지 막는다(DeleteNoteService 가 409).
-- 값 규칙(enum 값 집합, 판 > 0, 종류별 필수 열)은 DB 가 아니라 도메인이 지킨다.
--
-- 되돌리기: 기존 행을 덮는 문장이 없다. 아래 표를 지우고 열을 빼면 V45 상태다.
--   DROP TABLE meeting_review_item_citations, meeting_review_items, meeting_reviews,
--     meeting_approval_items, approved_knowledge_item_revision_evidence, approved_knowledge_relation_evidence,
--     approved_knowledge_item_evidence, approved_knowledge_item_revisions, approved_knowledge_evidence,
--     approved_knowledge_relations, approved_knowledge_items, meeting_approvals,
--     project_summary_statement_source_evidence, project_summary_statement_sources, project_summary_statements,
--     project_concept_summaries, project_analysis_requests, meeting_analysis_requests, diarization_segment_mappings;
--   ALTER TABLE projects DROP COLUMN description_revision, DROP COLUMN approval_version;
--   DROP INDEX uk_transcript_analysis_runs_note_completion_order;
--   ALTER TABLE transcript_analysis_runs DROP COLUMN completion_order;
--   ALTER TABLE diarization_jobs DROP COLUMN mapped_at;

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
  source_snapshot TEXT                        NOT NULL,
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

CREATE TABLE approved_knowledge_items
(
  id            VARCHAR(13)                 NOT NULL,
  project_id    VARCHAR(13)                 NOT NULL,
  revision      BIGINT                      NOT NULL,
  kind          VARCHAR(24)                 NOT NULL,
  content       TEXT                        NOT NULL,
  current       BOOLEAN                     NOT NULL,
  task_status   VARCHAR(16),
  assignee_text TEXT,
  due_text      TEXT,
  created_at    TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at    TIMESTAMP(6) WITH TIME ZONE NOT NULL,

  CONSTRAINT pk_approved_knowledge_items PRIMARY KEY (id),
  CONSTRAINT fk_approved_knowledge_items_project FOREIGN KEY (project_id) REFERENCES projects (id) ON DELETE CASCADE
);

CREATE INDEX idx_approved_knowledge_items_project ON approved_knowledge_items (project_id, id);

CREATE TABLE approved_knowledge_relations
(
  id                 VARCHAR(13)                 NOT NULL,
  project_id         VARCHAR(13)                 NOT NULL,
  approval_id        VARCHAR(13)                 NOT NULL,
  source_item_id     VARCHAR(13)                 NOT NULL,
  source_revision    BIGINT                      NOT NULL,
  target_item_id     VARCHAR(13)                 NOT NULL,
  target_revision    BIGINT                      NOT NULL,
  kind               TEXT                        NOT NULL,
  label              TEXT                        NOT NULL,
  definition_version BIGINT                      NOT NULL,
  reason             TEXT                        NOT NULL,
  conditions         TEXT,
  current            BOOLEAN                     NOT NULL,
  created_at         TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at         TIMESTAMP(6) WITH TIME ZONE NOT NULL,

  CONSTRAINT pk_approved_knowledge_relations PRIMARY KEY (id),
  CONSTRAINT fk_approved_knowledge_relations_project FOREIGN KEY (project_id) REFERENCES projects (id) ON DELETE CASCADE,
  CONSTRAINT fk_approved_knowledge_relations_approval FOREIGN KEY (approval_id) REFERENCES meeting_approvals (id),
  CONSTRAINT fk_approved_knowledge_relations_source FOREIGN KEY (source_item_id) REFERENCES approved_knowledge_items (id),
  CONSTRAINT fk_approved_knowledge_relations_target FOREIGN KEY (target_item_id) REFERENCES approved_knowledge_items (id)
);

CREATE INDEX idx_approved_knowledge_relations_project ON approved_knowledge_relations (project_id, id);
CREATE INDEX idx_approved_knowledge_relations_source ON approved_knowledge_relations (project_id, source_item_id);
CREATE INDEX idx_approved_knowledge_relations_target ON approved_knowledge_relations (project_id, target_item_id);
CREATE INDEX idx_approved_knowledge_relations_approval ON approved_knowledge_relations (approval_id);

CREATE TABLE approved_knowledge_evidence
(
  id                VARCHAR(13)                 NOT NULL,
  project_id        VARCHAR(13)                 NOT NULL,
  approval_id       VARCHAR(13)                 NOT NULL,
  note_id           VARCHAR(13)                 NOT NULL,
  segment_id        VARCHAR(13)                 NOT NULL,
  text              TEXT                        NOT NULL,
  proposal_id       VARCHAR(13),
  proposal_revision BIGINT,
  created_at        TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at        TIMESTAMP(6) WITH TIME ZONE NOT NULL,

  CONSTRAINT pk_approved_knowledge_evidence PRIMARY KEY (id),
  CONSTRAINT fk_approved_knowledge_evidence_project FOREIGN KEY (project_id) REFERENCES projects (id) ON DELETE CASCADE,
  CONSTRAINT fk_approved_knowledge_evidence_approval FOREIGN KEY (approval_id) REFERENCES meeting_approvals (id),
  CONSTRAINT fk_approved_knowledge_evidence_note FOREIGN KEY (note_id) REFERENCES notes (id) ON DELETE RESTRICT,
  CONSTRAINT fk_approved_knowledge_evidence_segment FOREIGN KEY (segment_id) REFERENCES transcript_segments (id) ON DELETE RESTRICT,
  CONSTRAINT fk_approved_knowledge_evidence_proposal
    FOREIGN KEY (proposal_id, proposal_revision) REFERENCES proposals (proposal_id, revision)
);

CREATE INDEX idx_approved_knowledge_evidence_project ON approved_knowledge_evidence (project_id, id);
CREATE INDEX idx_approved_knowledge_evidence_approval ON approved_knowledge_evidence (approval_id);

CREATE TABLE approved_knowledge_item_revisions
(
  id            VARCHAR(13)                 NOT NULL,
  item_id       VARCHAR(13)                 NOT NULL,
  revision      BIGINT                      NOT NULL,
  approval_id   VARCHAR(13)                 NOT NULL,
  kind          VARCHAR(24)                 NOT NULL,
  content       TEXT                        NOT NULL,
  current       BOOLEAN                     NOT NULL,
  task_status   VARCHAR(16),
  assignee_text TEXT,
  due_text      TEXT,
  created_at    TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at    TIMESTAMP(6) WITH TIME ZONE NOT NULL,

  CONSTRAINT pk_approved_knowledge_item_revisions PRIMARY KEY (id),
  CONSTRAINT fk_approved_knowledge_item_revisions_item
    FOREIGN KEY (item_id) REFERENCES approved_knowledge_items (id) ON DELETE CASCADE,
  CONSTRAINT fk_approved_knowledge_item_revisions_approval FOREIGN KEY (approval_id) REFERENCES meeting_approvals (id),
  CONSTRAINT uk_approved_knowledge_item_revisions_revision UNIQUE (item_id, revision)
);

CREATE TABLE approved_knowledge_item_evidence
(
  item_id     VARCHAR(13) NOT NULL,
  evidence_id VARCHAR(13) NOT NULL,

  CONSTRAINT pk_approved_knowledge_item_evidence PRIMARY KEY (item_id, evidence_id),
  CONSTRAINT fk_approved_knowledge_item_evidence_item
    FOREIGN KEY (item_id) REFERENCES approved_knowledge_items (id) ON DELETE CASCADE,
  CONSTRAINT fk_approved_knowledge_item_evidence_evidence
    FOREIGN KEY (evidence_id) REFERENCES approved_knowledge_evidence (id)
);

CREATE TABLE approved_knowledge_relation_evidence
(
  relation_id VARCHAR(13) NOT NULL,
  evidence_id VARCHAR(13) NOT NULL,

  CONSTRAINT pk_approved_knowledge_relation_evidence PRIMARY KEY (relation_id, evidence_id),
  CONSTRAINT fk_approved_knowledge_relation_evidence_relation
    FOREIGN KEY (relation_id) REFERENCES approved_knowledge_relations (id) ON DELETE CASCADE,
  CONSTRAINT fk_approved_knowledge_relation_evidence_evidence
    FOREIGN KEY (evidence_id) REFERENCES approved_knowledge_evidence (id)
);

CREATE TABLE approved_knowledge_item_revision_evidence
(
  revision_id VARCHAR(13) NOT NULL,
  evidence_id VARCHAR(13) NOT NULL,

  CONSTRAINT pk_approved_knowledge_item_revision_evidence PRIMARY KEY (revision_id, evidence_id),
  CONSTRAINT fk_approved_knowledge_item_revision_evidence_revision
    FOREIGN KEY (revision_id) REFERENCES approved_knowledge_item_revisions (id) ON DELETE CASCADE,
  CONSTRAINT fk_approved_knowledge_item_revision_evidence_evidence
    FOREIGN KEY (evidence_id) REFERENCES approved_knowledge_evidence (id)
);

CREATE TABLE meeting_approval_items
(
  approval_id          VARCHAR(13) NOT NULL,
  review_item_id       VARCHAR(13) NOT NULL,
  review_item_revision BIGINT      NOT NULL,
  item_id              VARCHAR(13) NOT NULL,
  item_revision        BIGINT      NOT NULL,

  CONSTRAINT pk_meeting_approval_items PRIMARY KEY (approval_id, review_item_id),
  CONSTRAINT fk_meeting_approval_items_approval
    FOREIGN KEY (approval_id) REFERENCES meeting_approvals (id) ON DELETE CASCADE,
  CONSTRAINT fk_meeting_approval_items_item FOREIGN KEY (item_id) REFERENCES approved_knowledge_items (id)
);

CREATE INDEX idx_meeting_approval_items_item ON meeting_approval_items (item_id);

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
  item_id             VARCHAR(13)                 NOT NULL,
  review_id           VARCHAR(13)                 NOT NULL,
  revision            BIGINT                      NOT NULL,
  kind                VARCHAR(24)                 NOT NULL,
  content             TEXT                        NOT NULL,
  included            BOOLEAN                     NOT NULL,
  proposal_id         VARCHAR(13),
  proposal_revision   BIGINT,
  authored_by_user_id VARCHAR(13),
  edited              BOOLEAN                     NOT NULL,
  assignee_text       TEXT,
  due_text            TEXT,
  created_at          TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at          TIMESTAMP(6) WITH TIME ZONE NOT NULL,

  CONSTRAINT pk_meeting_review_items PRIMARY KEY (item_id),
  CONSTRAINT fk_meeting_review_items_review FOREIGN KEY (review_id) REFERENCES meeting_reviews (id) ON DELETE CASCADE,
  CONSTRAINT fk_meeting_review_items_proposal
    FOREIGN KEY (proposal_id, proposal_revision) REFERENCES proposals (proposal_id, revision)
);

CREATE INDEX idx_meeting_review_items_review ON meeting_review_items (review_id);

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

CREATE TABLE project_analysis_requests
(
  id                   VARCHAR(13)                 NOT NULL,
  project_id           VARCHAR(13)                 NOT NULL,
  requested_by         VARCHAR(13)                 NOT NULL,
  purpose              VARCHAR(24)                 NOT NULL,
  description_revision BIGINT                      NOT NULL,
  approval_version     BIGINT                      NOT NULL,
  request_body         TEXT                        NOT NULL,
  note_id              VARCHAR(13),
  review_id            VARCHAR(13),
  review_revision      BIGINT,
  run_id               VARCHAR(13),
  input_version        TEXT,
  callback_body        TEXT,
  created_at           TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at           TIMESTAMP(6) WITH TIME ZONE NOT NULL,

  CONSTRAINT pk_project_analysis_requests PRIMARY KEY (id),
  CONSTRAINT fk_project_analysis_requests_project FOREIGN KEY (project_id) REFERENCES projects (id) ON DELETE CASCADE,
  CONSTRAINT fk_project_analysis_requests_note FOREIGN KEY (note_id) REFERENCES notes (id) ON DELETE CASCADE,
  CONSTRAINT fk_project_analysis_requests_review FOREIGN KEY (review_id) REFERENCES meeting_reviews (id) ON DELETE CASCADE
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
    FOREIGN KEY (statement_id) REFERENCES project_summary_statements (id) ON DELETE CASCADE,
  CONSTRAINT fk_project_summary_statement_sources_item FOREIGN KEY (item_id) REFERENCES approved_knowledge_items (id)
);

CREATE INDEX idx_project_summary_statement_sources_statement ON project_summary_statement_sources (statement_id);

CREATE TABLE project_summary_statement_source_evidence
(
  source_id   VARCHAR(13) NOT NULL,
  evidence_id VARCHAR(13) NOT NULL,

  CONSTRAINT pk_project_summary_statement_source_evidence PRIMARY KEY (source_id, evidence_id),
  CONSTRAINT fk_project_summary_statement_source_evidence_source
    FOREIGN KEY (source_id) REFERENCES project_summary_statement_sources (id) ON DELETE CASCADE,
  CONSTRAINT fk_project_summary_statement_source_evidence_evidence
    FOREIGN KEY (evidence_id) REFERENCES approved_knowledge_evidence (id)
);
