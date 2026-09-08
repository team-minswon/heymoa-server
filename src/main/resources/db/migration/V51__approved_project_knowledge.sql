-- 최초 저장 설명을 기준 판으로 둡니다. 과거 수정 횟수나 승인 사실을 합성하지 않습니다.
ALTER TABLE projects ADD COLUMN description_revision BIGINT NOT NULL DEFAULT 0 CHECK (description_revision >= 0);
ALTER TABLE projects ADD COLUMN approval_version BIGINT NOT NULL DEFAULT 0 CHECK (approval_version >= 0);

CREATE TABLE approved_knowledge_items (
    id VARCHAR(13) PRIMARY KEY,
    project_id VARCHAR(13) NOT NULL REFERENCES projects(id),
    revision BIGINT NOT NULL CHECK (revision > 0),
    kind VARCHAR(24) NOT NULL,
    content TEXT NOT NULL,
    current BOOLEAN NOT NULL,
    task_status VARCHAR(16),
    assignee_text TEXT,
    due_text TEXT,
    evidence_ids TEXT[] NOT NULL,
    created_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    CHECK ((kind = 'ACTION_ITEM' AND task_status IS NOT NULL AND task_status IN ('OPEN', 'COMPLETED', 'CANCELLED'))
        OR (kind <> 'ACTION_ITEM' AND task_status IS NULL))
);
CREATE INDEX idx_approved_knowledge_items_project ON approved_knowledge_items(project_id, id);

CREATE TABLE approved_knowledge_relations (
    id VARCHAR(13) PRIMARY KEY,
    project_id VARCHAR(13) NOT NULL REFERENCES projects(id),
    source JSONB NOT NULL,
    target JSONB NOT NULL,
    kind TEXT NOT NULL,
    label TEXT NOT NULL,
    definition_version BIGINT NOT NULL CHECK (definition_version > 0),
    reason TEXT NOT NULL,
    conditions TEXT,
    current BOOLEAN NOT NULL,
    evidence_ids TEXT[] NOT NULL,
    created_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP(6) WITH TIME ZONE NOT NULL
);
CREATE INDEX idx_approved_knowledge_relations_project ON approved_knowledge_relations(project_id, id);

CREATE TABLE approved_knowledge_evidence (
    id VARCHAR(13) PRIMARY KEY,
    project_id VARCHAR(13) NOT NULL REFERENCES projects(id),
    note_id VARCHAR(13) NOT NULL REFERENCES notes(id),
    segment_id VARCHAR(13) NOT NULL REFERENCES transcript_segments(id),
    text TEXT NOT NULL,
    original_proposal_ref JSONB,
    created_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP(6) WITH TIME ZONE NOT NULL
);
CREATE INDEX idx_approved_knowledge_evidence_project ON approved_knowledge_evidence(project_id, id);
