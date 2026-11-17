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

CREATE TABLE project_knowledge_deletion_changes (
    project_id VARCHAR(13) NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    item_id VARCHAR(13) NOT NULL,
    approval_version BIGINT NOT NULL,
    ended BOOLEAN NOT NULL,
    PRIMARY KEY (project_id, item_id)
);
