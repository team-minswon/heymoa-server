-- 실제 종결 시점부터 기록합니다. 과거 시각이나 실행 ID로 순서를 backfill하지 않습니다.
-- 앱을 되돌릴 때 nullable 열을 남길 수 있습니다. 기존 원본과 완료 사실은 변경하지 않습니다.
ALTER TABLE transcript_analysis_runs ADD COLUMN completion_order BIGINT;
ALTER TABLE transcript_analysis_runs ADD CONSTRAINT ck_run_completion_order
    CHECK (completion_order IS NULL OR (completion_order > 0 AND completed_at IS NOT NULL));
CREATE UNIQUE INDEX uk_run_note_completion_order
    ON transcript_analysis_runs (note_id, completion_order) WHERE completion_order IS NOT NULL;
