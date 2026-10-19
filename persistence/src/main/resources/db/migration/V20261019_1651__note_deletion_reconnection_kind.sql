-- 기존 요청 저장소를 공유하되 일반 분석의 latest/flow/retry에서는 전용 후처리를 제외합니다.
ALTER TABLE meeting_analysis_requests ADD COLUMN kind VARCHAR(40) NOT NULL DEFAULT 'ANALYSIS';
CREATE INDEX idx_meeting_analysis_reconnection ON meeting_analysis_requests (kind, note_id, created_at, id)
    WHERE kind = 'NOTE_DELETION_RECONNECTION';
