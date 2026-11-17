SET LOCAL lock_timeout = '5s';

CREATE INDEX idx_meeting_analysis_requests_unsettled
    ON meeting_analysis_requests (created_at)
    WHERE kind = 'ANALYSIS' AND settled_at IS NULL AND rejected_at IS NULL AND expired_at IS NULL;

DROP INDEX idx_meeting_analysis_requests_expiry;
