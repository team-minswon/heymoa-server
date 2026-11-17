SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '5s';

CREATE INDEX idx_transcript_analysis_runs_in_progress
  ON transcript_analysis_runs (created_at, id)
  WHERE completed_at IS NULL;
