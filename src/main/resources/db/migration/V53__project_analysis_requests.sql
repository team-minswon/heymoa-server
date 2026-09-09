-- 요약·비교 요청 원본과 종결 본문을 승인 정본과 분리하여 보관합니다.
-- 기존 데이터는 변경하지 않으며 앱을 되돌려도 요청 이력을 남깁니다.
CREATE TABLE project_analysis_requests (
    id VARCHAR(13) PRIMARY KEY,
    project_id VARCHAR(13) NOT NULL REFERENCES projects(id),
    requested_by VARCHAR(13) NOT NULL,
    purpose VARCHAR(24) NOT NULL,
    description_revision BIGINT NOT NULL,
    approval_version BIGINT NOT NULL,
    request_body TEXT NOT NULL,
    run_id VARCHAR(13),
    input_version TEXT,
    callback_body TEXT,
    created_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP(6) WITH TIME ZONE NOT NULL
);
CREATE UNIQUE INDEX idx_project_analysis_requests_run ON project_analysis_requests(run_id) WHERE run_id IS NOT NULL;
CREATE INDEX idx_project_analysis_requests_project ON project_analysis_requests(project_id);
