-- APP-898: 회의·MCP 전사 이어 읽기와 최신/만료 분석 요청 조회를 지원합니다.
-- 일반 CREATE INDEX는 생성 동안 해당 표 쓰기를 막으므로 배포 시 잠금 대기를 확인합니다.
-- 새 인덱스의 선두 열과 중복되는 기존 일반 인덱스는 새 인덱스 생성 뒤 교체합니다.
-- 기존 코드도 같은 선두 열로 조회할 수 있어 롤링 중 호환됩니다. UNIQUE 인덱스는 유지합니다.
-- 되돌리려면 먼저 아래 세 인덱스를 복원하고 신규 인덱스 다섯 개만 삭제합니다.
-- CREATE INDEX idx_transcript_segments_note_started ON transcript_segments (note_id, started_at_ms);
-- CREATE INDEX idx_meeting_analysis_requests_note ON meeting_analysis_requests (note_id);
-- CREATE INDEX idx_project_analysis_requests_project ON project_analysis_requests (project_id);
-- 행 데이터는 바뀌지 않습니다.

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
