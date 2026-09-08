-- 검토본은 원장과 분리합니다. 되돌릴 때 표를 남겨 사람의 편집과 원본 출처를 보존합니다.
CREATE TABLE meeting_reviews (
    id VARCHAR(13) PRIMARY KEY,
    note_id VARCHAR(13) NOT NULL UNIQUE REFERENCES notes(id),
    revision BIGINT NOT NULL CHECK (revision > 0),
    items JSONB NOT NULL,
    created_at TIMESTAMP(3) WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP(3) WITH TIME ZONE NOT NULL
);
