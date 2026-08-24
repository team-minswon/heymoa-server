CREATE TABLE analysis_request_candidate_ledgers
(
  analysis_id  VARCHAR(13)                 NOT NULL,
  snapshot_key VARCHAR(64)                 NOT NULL,
  payload      TEXT                        NOT NULL,
  created_at   TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_analysis_request_candidate_ledgers PRIMARY KEY (analysis_id),
  CONSTRAINT fk_analysis_request_candidate_ledgers_job FOREIGN KEY (analysis_id)
    REFERENCES analysis_jobs (id) ON DELETE CASCADE
);

CREATE TABLE meeting_item_source_candidates
(
  id                 VARCHAR(13)                 NOT NULL,
  meeting_item_id    VARCHAR(13)                 NOT NULL,
  candidate_id       VARCHAR(13)                 NOT NULL,
  candidate_revision BIGINT                      NOT NULL,
  position           INTEGER                     NOT NULL,
  created_at         TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at         TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_meeting_item_source_candidates PRIMARY KEY (id),
  CONSTRAINT fk_meeting_item_source_candidates_item FOREIGN KEY (meeting_item_id)
    REFERENCES meeting_items (id) ON DELETE CASCADE,
  CONSTRAINT uk_meeting_item_source_candidates_position UNIQUE (meeting_item_id, position),
  CONSTRAINT uk_meeting_item_source_candidates_pair UNIQUE (meeting_item_id, candidate_id, candidate_revision),
  CONSTRAINT ck_meeting_item_source_candidates_revision CHECK (candidate_revision > 0),
  CONSTRAINT ck_meeting_item_source_candidates_position CHECK (position >= 0)
);

CREATE INDEX idx_meeting_item_source_candidates_candidate
  ON meeting_item_source_candidates (candidate_id, candidate_revision);
