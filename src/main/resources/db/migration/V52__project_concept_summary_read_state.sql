-- 최신 접수 상태와 이전 성공을 분리하여 실패·재요청이 성공 출처를 덮지 않도록 합니다.
-- 기존 원본·승인 표를 변경하지 않는 추가 저장이며 되돌릴 때 이 표를 남겨 보관 결과를 유지합니다.
CREATE TABLE project_concept_summaries (
    project_id VARCHAR(13) PRIMARY KEY REFERENCES projects(id),
    status VARCHAR(24) NOT NULL,
    generation JSONB,
    last_success JSONB,
    created_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP(6) WITH TIME ZONE NOT NULL
);
