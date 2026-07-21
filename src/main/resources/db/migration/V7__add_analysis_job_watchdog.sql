ALTER TABLE analysis_jobs
  ADD COLUMN retried_by_watchdog BOOLEAN NOT NULL DEFAULT FALSE;
