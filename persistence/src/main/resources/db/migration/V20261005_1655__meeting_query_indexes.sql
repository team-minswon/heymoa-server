CREATE INDEX idx_transcript_segments_note_cursor
    ON transcript_segments (note_id, started_at_ms, sequence);

CREATE INDEX idx_meeting_analysis_requests_note_latest
    ON meeting_analysis_requests (note_id, created_at DESC, id DESC);

CREATE INDEX idx_project_analysis_requests_project_purpose_latest
    ON project_analysis_requests (project_id, purpose, created_at DESC, id DESC);

CREATE INDEX idx_meeting_analysis_requests_expiry
    ON meeting_analysis_requests (created_at)
    WHERE callback_body IS NULL AND rejected_at IS NULL AND expired_at IS NULL;

CREATE INDEX idx_project_analysis_requests_expiry
    ON project_analysis_requests (created_at)
    WHERE callback_body IS NULL AND expired_at IS NULL;

DROP INDEX idx_transcript_segments_note_started;
DROP INDEX idx_meeting_analysis_requests_note;
DROP INDEX idx_project_analysis_requests_project;
