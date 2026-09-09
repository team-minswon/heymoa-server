CREATE UNIQUE INDEX uq_meeting_analysis_requests_run_id
    ON meeting_analysis_requests (run_id) WHERE run_id IS NOT NULL;
