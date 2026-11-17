ALTER TABLE meeting_analysis_requests ADD COLUMN kind VARCHAR(40) NOT NULL DEFAULT 'ANALYSIS';
CREATE INDEX idx_meeting_analysis_reconnection ON meeting_analysis_requests (kind, note_id, created_at, id)
    WHERE kind = 'NOTE_DELETION_RECONNECTION';
