ALTER TABLE analysis_jobs
  ADD COLUMN retried_by_watchdog BOOLEAN NOT NULL DEFAULT FALSE;

CREATE INDEX idx_analysis_jobs_watchdog ON analysis_jobs (updated_at)
  WHERE status IN ('PENDING', 'RUNNING');
