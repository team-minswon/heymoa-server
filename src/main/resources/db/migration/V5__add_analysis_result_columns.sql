ALTER TABLE analysis_jobs
  ADD COLUMN overview      TEXT,
  ADD COLUMN action_items  TEXT,
  ADD COLUMN insights      TEXT,
  ADD COLUMN error_code    VARCHAR(50),
  ADD COLUMN error_message TEXT;
