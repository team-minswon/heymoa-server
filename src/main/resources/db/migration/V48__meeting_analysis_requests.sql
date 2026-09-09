-- 새 요청의 원본과 전송 본문을 고정합니다. 기존 analysis 기록은 변경하지 않습니다.
-- 앱을 되돌릴 때 이 테이블을 남겨 요청과 종결 결과를 보존합니다.
-- 노트가 지워지면 같이 지웁니다. 다른 노트 자식 표(V18·V23)와 같은 정책이고 DeleteNoteService 는 FK 에 맡깁니다.
CREATE TABLE meeting_analysis_requests (
    id VARCHAR(13) PRIMARY KEY,
    note_id VARCHAR(13) NOT NULL REFERENCES notes(id) ON DELETE CASCADE,
    requested_by VARCHAR(13) NOT NULL,
    source_snapshot TEXT NOT NULL,
    request_body TEXT NOT NULL,
    run_id VARCHAR(13),
    input_version TEXT,
    callback_body TEXT,
    created_at TIMESTAMP(3) WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP(3) WITH TIME ZONE NOT NULL,
    CONSTRAINT ck_meeting_request_execution CHECK ((run_id IS NULL) = (input_version IS NULL)),
    CONSTRAINT ck_meeting_request_callback CHECK (callback_body IS NULL OR run_id IS NOT NULL)
);
CREATE INDEX idx_meeting_analysis_requests_note ON meeting_analysis_requests(note_id);
