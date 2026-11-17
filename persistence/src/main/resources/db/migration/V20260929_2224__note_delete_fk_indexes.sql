SET LOCAL lock_timeout = '5s';

CREATE INDEX idx_proposal_citations_transcript_segment_id ON proposal_citations (transcript_segment_id);
CREATE INDEX idx_meeting_review_item_citations_segment_id ON meeting_review_item_citations (segment_id);
CREATE INDEX idx_diarization_segment_mappings_segment_id ON diarization_segment_mappings (segment_id);
CREATE INDEX idx_project_summary_statement_source_evidence_segment_id
    ON project_summary_statement_source_evidence (segment_id);
CREATE INDEX idx_knowledge_relation_evidence_segment_id ON knowledge_relation_evidence (segment_id);
CREATE INDEX idx_transcript_segments_transcription_session_id ON transcript_segments (transcription_session_id);
CREATE INDEX idx_meeting_review_items_proposal_id_proposal_revision
    ON meeting_review_items (proposal_id, proposal_revision);

DROP INDEX IF EXISTS idx_agent_chats_user_id;
DROP INDEX IF EXISTS idx_tool_connections_workspace_id;
DROP INDEX IF EXISTS idx_speaker_assignments_note;
DROP INDEX IF EXISTS idx_meeting_item_evidence_item;
DROP INDEX IF EXISTS idx_meeting_items_analysis;

DROP INDEX IF EXISTS ix_agent_chat_turns_stale;
DROP INDEX IF EXISTS idx_analysis_jobs_watchdog;
