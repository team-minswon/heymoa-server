-- 검토본은 원장과 분리합니다. 되돌릴 때 표를 남겨 사람의 편집과 원본 출처를 보존합니다.
-- 노트가 지워지면 같이 지웁니다. 다른 노트 자식 표(V18·V23)와 같은 정책이고 DeleteNoteService 는 FK 에 맡깁니다.
CREATE TABLE meeting_reviews (
    id VARCHAR(13) PRIMARY KEY,
    note_id VARCHAR(13) NOT NULL UNIQUE REFERENCES notes(id) ON DELETE CASCADE,
    revision BIGINT NOT NULL CHECK (revision > 0),
    items JSONB NOT NULL,
    created_at TIMESTAMP(3) WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP(3) WITH TIME ZONE NOT NULL
);
