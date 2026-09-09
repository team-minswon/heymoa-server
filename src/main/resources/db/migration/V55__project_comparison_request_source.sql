-- 비교 요청의 실제 회의와 검토본 출처를 보관합니다. 기존 요약 행은 null을 유지합니다.
-- 원문이나 기존 행을 덮지 않으며 앱을 되돌릴 때 열은 남겨 출처를 보존합니다.
-- 원본 회의 삭제 정책은 미정이므로 이 출처에 삭제 동작을 추가하지 않습니다.
ALTER TABLE project_analysis_requests
    ADD COLUMN note_id VARCHAR(13),
    ADD COLUMN review_id VARCHAR(13),
    ADD COLUMN review_revision BIGINT;
