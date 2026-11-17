SET LOCAL lock_timeout = '5s';

ALTER TABLE meeting_analysis_requests
    ADD COLUMN expired_at TIMESTAMPTZ,
    ADD COLUMN late_callback_at TIMESTAMPTZ;

ALTER TABLE project_analysis_requests
    ADD COLUMN expired_at TIMESTAMPTZ,
    ADD COLUMN late_callback_at TIMESTAMPTZ;
