-- 회의가 없는 프로젝트도 요약 요청 이력이 있으면 삭제가 막히던 FK를 수정합니다.
-- 요청 원본과 요약은 프로젝트에 종속되므로 프로젝트를 명시적으로 삭제할 때 함께 삭제합니다.
-- 마이그레이션 자체는 기존 행을 변경하지 않습니다. 되돌릴 때는 CASCADE 없는 FK로 교체합니다.
-- 이후 프로젝트 삭제로 제거된 기록은 백업 없이는 복원할 수 없습니다.
-- 승인 근거의 원본 회의 삭제 정책은 별도 결정이 필요하므로 해당 FK는 변경하지 않습니다.
ALTER TABLE project_concept_summaries
    DROP CONSTRAINT project_concept_summaries_project_id_fkey,
    ADD CONSTRAINT project_concept_summaries_project_id_fkey
        FOREIGN KEY (project_id) REFERENCES projects(id) ON DELETE CASCADE;

ALTER TABLE project_analysis_requests
    DROP CONSTRAINT project_analysis_requests_project_id_fkey,
    ADD CONSTRAINT project_analysis_requests_project_id_fkey
        FOREIGN KEY (project_id) REFERENCES projects(id) ON DELETE CASCADE;
