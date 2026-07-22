ALTER TABLE notes
  ADD COLUMN meeting_status VARCHAR(20) NOT NULL DEFAULT 'IN_PROGRESS';

CREATE TABLE analysis_jobs
(
  id         VARCHAR(13)                 NOT NULL,
  note_id    VARCHAR(13)                 NOT NULL,
  status     VARCHAR(20)                 NOT NULL,
  created_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_analysis_jobs PRIMARY KEY (id),
  CONSTRAINT fk_analysis_jobs_note FOREIGN KEY (note_id) REFERENCES notes (id)
);

CREATE INDEX idx_analysis_jobs_note_id ON analysis_jobs (note_id);
