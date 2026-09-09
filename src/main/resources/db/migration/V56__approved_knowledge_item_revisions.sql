-- 실제 변경 직전 값을 저장합니다. 과거 revision이나 승인 시각을 합성하지 않습니다.
-- 기존 항목·관계·근거 및 삭제 FK는 변경하지 않습니다. 구버전 복귀 시에도 이력 표를 보존합니다.
CREATE TABLE approved_knowledge_item_revisions (
    id VARCHAR(13) PRIMARY KEY,
    item_id VARCHAR(13) NOT NULL REFERENCES approved_knowledge_items(id),
    revision BIGINT NOT NULL CHECK (revision > 0),
    kind VARCHAR(24) NOT NULL,
    snapshot JSONB NOT NULL,
    created_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    UNIQUE (item_id, revision)
);
