-- 최초 확정 기록만 추가합니다. 과거 검토본을 확정으로 합성하지 않습니다.
-- 되돌릴 때도 승인 기록과 확정 표시는 보존하며 원본 삭제 FK 정책은 유지합니다.
CREATE TABLE meeting_approvals (
    id VARCHAR(13) PRIMARY KEY,
    project_id VARCHAR(13) NOT NULL REFERENCES projects(id),
    note_id VARCHAR(13) NOT NULL UNIQUE REFERENCES notes(id),
    approved_by VARCHAR(13) NOT NULL REFERENCES users(id),
    request_body TEXT NOT NULL,
    result JSONB NOT NULL,
    created_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP(6) WITH TIME ZONE NOT NULL
);
ALTER TABLE meeting_reviews ADD COLUMN approval_request_id VARCHAR(13) REFERENCES meeting_approvals(id);
