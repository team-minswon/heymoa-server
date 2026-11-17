ALTER TABLE analysis_jobs
  DROP COLUMN overview,
  DROP COLUMN action_items,
  DROP COLUMN insights;

CREATE TABLE meeting_items (
  id          VARCHAR(13) PRIMARY KEY,
  analysis_id VARCHAR(13) NOT NULL REFERENCES analysis_jobs(id) ON DELETE CASCADE,
  note_id     VARCHAR(13) NOT NULL REFERENCES notes(id) ON DELETE CASCADE,
  kind        VARCHAR(20) NOT NULL CHECK (kind IN ('OVERVIEW','ACTION_ITEM','DECISION')),
  position    INT         NOT NULL,
  content     TEXT        NOT NULL,
  status      VARCHAR(20) NOT NULL DEFAULT 'PROPOSED'
                CHECK (status IN ('PROPOSED','CONFIRMED','REJECTED','DONE')),
  origin      VARCHAR(10) NOT NULL DEFAULT 'AI' CHECK (origin IN ('AI','USER')),
  created_at  TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at  TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  UNIQUE (analysis_id, kind, position)
);

CREATE TABLE meeting_item_evidence (
  id                    VARCHAR(13) PRIMARY KEY,
  meeting_item_id       VARCHAR(13) NOT NULL REFERENCES meeting_items(id) ON DELETE CASCADE,
  transcript_segment_id VARCHAR(13) NOT NULL REFERENCES transcript_segments(id) ON DELETE CASCADE,
  position              INT NOT NULL CHECK (position BETWEEN 0 AND 2),
  created_at  TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at  TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  UNIQUE (meeting_item_id, position),
  UNIQUE (meeting_item_id, transcript_segment_id)
);

CREATE INDEX idx_meeting_items_analysis ON meeting_items (analysis_id);
CREATE INDEX idx_meeting_items_note ON meeting_items (note_id);
CREATE INDEX idx_meeting_item_evidence_item ON meeting_item_evidence (meeting_item_id);
CREATE INDEX idx_meeting_item_evidence_segment ON meeting_item_evidence (transcript_segment_id);
