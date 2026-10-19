-- 회의 상태·분석·승인과 무관하게 회의록을 물리 삭제합니다.
-- 회의 소유 데이터와 발화 근거는 함께 지우고, 프로젝트로 승계된 결정·할 일과 종료 이력을 보존합니다.
-- 승인된 검토 항목의 소유자는 프로젝트이며 삭제한 회의를 가리키는 출처만 비웁니다.
-- 되돌리기: 아래 FK의 ON DELETE를 원래 NO ACTION(승인→노트는 RESTRICT)으로 돌립니다.
-- 이미 삭제한 회의·근거·검토본 원문은 복원되지 않으며 복구에는 백업이 필요합니다.

-- 프로젝트 확정 기록과 승계 항목은 회의 없이도 프로젝트에 소속됩니다.
ALTER TABLE meeting_approvals ALTER COLUMN note_id DROP NOT NULL;
ALTER TABLE meeting_approvals DROP CONSTRAINT fk_meeting_approvals_note;
ALTER TABLE meeting_approvals ADD CONSTRAINT fk_meeting_approvals_note
    FOREIGN KEY (note_id) REFERENCES notes (id) ON DELETE SET NULL;
ALTER TABLE meeting_reviews ALTER COLUMN note_id DROP NOT NULL;
ALTER TABLE meeting_reviews DROP CONSTRAINT fk_meeting_reviews_note;
ALTER TABLE meeting_reviews ADD CONSTRAINT fk_meeting_reviews_note
    FOREIGN KEY (note_id) REFERENCES notes (id) ON DELETE SET NULL;
ALTER TABLE meeting_reviews ADD CONSTRAINT ck_meeting_reviews_owner
    CHECK (note_id IS NOT NULL OR approval_id IS NOT NULL);

ALTER TABLE meeting_review_item_citations DROP CONSTRAINT fk_meeting_review_item_citations_segment;
ALTER TABLE meeting_review_item_citations ADD CONSTRAINT fk_meeting_review_item_citations_segment
    FOREIGN KEY (segment_id) REFERENCES transcript_segments (id) ON DELETE CASCADE;

ALTER TABLE knowledge_relation_evidence DROP CONSTRAINT fk_knowledge_relation_evidence_segment;
ALTER TABLE knowledge_relation_evidence ADD CONSTRAINT fk_knowledge_relation_evidence_segment
    FOREIGN KEY (segment_id) REFERENCES transcript_segments (id) ON DELETE CASCADE;

ALTER TABLE project_summary_statement_source_evidence DROP CONSTRAINT fk_project_summary_statement_source_evidence_segment;
ALTER TABLE project_summary_statement_source_evidence ADD CONSTRAINT fk_project_summary_statement_source_evidence_segment
    FOREIGN KEY (segment_id) REFERENCES transcript_segments (id) ON DELETE CASCADE;

-- 과거 삭제 뒤 남은 메일은 PDF 정리 의도를 보존한 다음 지웁니다. 본문·수신자·PDF 복원에는 백업이 필요합니다.
INSERT INTO outbox_events (event_type, aggregate_id, payload, created_at, updated_at)
SELECT 'NOTE_SHARE_PDF_PURGE', m.note_id, jsonb_build_object('objectKey', m.object_key), now(), now()
FROM note_share_mails m WHERE NOT EXISTS (SELECT 1 FROM notes n WHERE n.id = m.note_id);
DELETE FROM note_share_mails m WHERE NOT EXISTS (SELECT 1 FROM notes n WHERE n.id = m.note_id);
DELETE FROM note_result_mails m WHERE NOT EXISTS (SELECT 1 FROM notes n WHERE n.id = m.note_id);
ALTER TABLE note_share_mails ADD CONSTRAINT fk_note_share_mails_note
    FOREIGN KEY (note_id) REFERENCES notes (id) ON DELETE CASCADE;
ALTER TABLE note_result_mails ADD CONSTRAINT fk_note_result_mails_note
    FOREIGN KEY (note_id) REFERENCES notes (id) ON DELETE CASCADE;
CREATE INDEX idx_note_share_mails_note ON note_share_mails (note_id);
CREATE INDEX idx_note_result_mails_note ON note_result_mails (note_id);

-- 내용 없이 식별자와 변경 판만 남깁니다. 회의 삭제 뒤 AI의 증분 색인이 삭제·근거 변경을 따라잡는 입력입니다.
CREATE TABLE project_knowledge_deletion_changes (
    project_id VARCHAR(13) NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    item_id VARCHAR(13) NOT NULL,
    approval_version BIGINT NOT NULL,
    ended BOOLEAN NOT NULL,
    PRIMARY KEY (project_id, item_id)
);

