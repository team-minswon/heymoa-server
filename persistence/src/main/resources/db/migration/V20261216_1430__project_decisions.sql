SET LOCAL lock_timeout = '5s';

-- 사람이 만들거나 고치거나 끝낸 결정. 회의에서 나온 결정은 meeting_review_items.item_id 와 같은 ID 를 쓴다.
CREATE TABLE project_decisions
(
  id                   VARCHAR(13)                 NOT NULL,
  project_id           VARCHAR(13)                 NOT NULL,
  from_meeting         BOOLEAN                     NOT NULL,
  created_by           VARCHAR(13),
  revision             BIGINT                      NOT NULL,
  content              TEXT                        NOT NULL,
  edited               BOOLEAN                     NOT NULL,
  approval_version     BIGINT                      NOT NULL,
  ended_at             TIMESTAMP(6) WITH TIME ZONE,
  ended_by             VARCHAR(13),
  ended_by_approval_id VARCHAR(13),
  end_reason           TEXT,
  superseded_by        VARCHAR(13),
  created_at           TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at           TIMESTAMP(6) WITH TIME ZONE NOT NULL,

  CONSTRAINT pk_project_decisions PRIMARY KEY (id),
  CONSTRAINT fk_project_decisions_project FOREIGN KEY (project_id) REFERENCES projects (id) ON DELETE CASCADE
);

CREATE INDEX idx_project_decisions_project ON project_decisions (project_id, id);
CREATE INDEX idx_project_decisions_superseded_by ON project_decisions (superseded_by);

CREATE TABLE project_decision_revisions
(
  id          VARCHAR(13)                 NOT NULL,
  decision_id VARCHAR(13)                 NOT NULL,
  revision    BIGINT                      NOT NULL,
  content     TEXT                        NOT NULL,
  changed_by  VARCHAR(13),
  created_at  TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at  TIMESTAMP(6) WITH TIME ZONE NOT NULL,

  CONSTRAINT pk_project_decision_revisions PRIMARY KEY (id),
  CONSTRAINT fk_project_decision_revisions_decision
    FOREIGN KEY (decision_id) REFERENCES project_decisions (id) ON DELETE CASCADE,
  CONSTRAINT uk_project_decision_revisions_revision UNIQUE (decision_id, revision)
);
