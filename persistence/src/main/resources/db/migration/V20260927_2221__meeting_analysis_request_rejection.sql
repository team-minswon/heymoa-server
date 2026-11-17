ALTER TABLE meeting_analysis_requests
  ADD COLUMN rejected_at TIMESTAMP(6) WITH TIME ZONE,
  ADD COLUMN rejection   TEXT;
